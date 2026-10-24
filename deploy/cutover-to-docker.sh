#!/usr/bin/env bash
# 한 번만 쓴다: 호스트 구성(jar + musicletter@<슬롯>, 호스트 nginx, 공유 MySQL·Redis)에서 컨테이너 스택으로 옮긴다. root 로 실행.
#   sudo /opt/musicletter/cutover-to-docker.sh <태그> [--reset-target]
#
# 전제(README "컨테이너 전환"):
#   - Ansible(docker·stack 역할)이 ml-mysql·ml-redis 를 빈 채로 띄워 두었다(앱 DB 사용자 포함).
#   - deploy.sh pull <태그> 로 이미지 ghcr.io/minjae5024/music-letter:<태그> 를 받아 두었다.
# 순서(쓰기 정지 1~3분):
#   사전 점검 → 쓰기 정지(호스트 슬롯 정지) → 호스트 MySQL 덤프(보관) → ml-mysql 에 적재 → 표마다 행 수 비교
#   → 호스트 Redis 의 ml:* 키를 MIGRATE COPY(TTL 유지)로 ml-redis 에 → 키 수 비교 → 슬롯 기록·업스트림 → ml-app-blue 기동·헬스
#   → 호스트 nginx 정지·비활성 → ml-nginx 기동 → 127.0.0.1:8080 헬스 → 호스트 슬롯 비활성 → 끝.
# 실패하면 되돌린다: ml-nginx·ml-app-blue 정지 → 호스트 nginx·원래 슬롯 다시 시작. 호스트 DB·Redis 는 읽기만 했으므로 그대로다.
# 되돌린 뒤 다시 하려면 --reset-target 으로 ml-mysql 의 musicletter 를 비우고 시작한다(컨테이너 쪽 데이터만 지운다).
# 호스트 쪽 musicletter 스키마·ACL 사용자는 관찰 기간 뒤에 따로 지운다(README).
set -euo pipefail
export LC_ALL=C

TAG="${1:-}"
RESET_TARGET="${2:-}"
IMAGE_REPO=ghcr.io/minjae5024/music-letter
APP_DIR=/opt/musicletter
COMPOSE_FILE="$APP_DIR/docker/compose.yml"
UPSTREAM="$APP_DIR/nginx-upstream/upstream.conf"
SLOTS="$APP_DIR/slots"
RELEASES="$APP_DIR/releases"
HOST_UPSTREAM=/etc/nginx/musicletter-upstream.conf
APP_ENV=/etc/musicletter.env
BACKUP_DIR=/var/backups/musicletter-cutover
DB=musicletter
TARGET_REDIS_IP=172.31.240.12

step() { echo; echo "== $*"; }
die() { echo "CUTOVER FAILED: $*" >&2; exit 1; }

if ! [[ "$TAG" =~ ^[0-9a-f]{12,40}$ ]]; then
  echo "usage: cutover-to-docker.sh <commit 12-40 hex> [--reset-target]" >&2
  exit 1
fi
IMAGE="$IMAGE_REPO:$TAG"

# /etc/musicletter.env 에서 키 하나를 읽는다(source 하지 않는다. backup.sh 와 같다).
env_value() {
  sed -n "s/^$2=//p" "$1" 2>/dev/null | head -n 1
}

# ml-mysql 안에서 root 로 SQL 을 stdin 으로 돌린다(비밀번호는 컨테이너 환경에서 MYSQL_PWD 로).
target_mysql() {
  docker exec -i ml-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N "$@"' sh "$@"
}

# ml-redis 안에서 운영 사용자(ml-ops, 비밀번호는 컨테이너의 REDISCLI_AUTH)로.
target_redis() {
  docker exec -i ml-redis redis-cli --user ml-ops --no-auth-warning "$@"
}

wait_url() {
  local i body
  for i in $(seq 1 "$2"); do
    sleep 2
    body="$(curl -fsS --max-time 2 "$1" 2>/dev/null)" || continue
    if [[ "$body" == *'"status":"ok"'* ]]; then
      echo "healthy after $((i * 2))s: $1"
      return 0
    fi
  done
  return 1
}

compose() {
  ML_IMAGE_BLUE="$IMAGE" ML_IMAGE_GREEN="$IMAGE" docker compose -f "$COMPOSE_FILE" --profile app "$@"
}

step "사전 점검"
docker image inspect "$IMAGE" >/dev/null 2>&1 || die "이미지 $IMAGE 가 없다(deploy.sh pull $TAG)"
for c in ml-mysql ml-redis; do
  [ "$(docker inspect -f '{{.State.Health.Status}}' "$c" 2>/dev/null)" = healthy ] || die "$c 가 healthy 가 아니다(Ansible stack 역할)"
done
if docker ps --format '{{.Names}}' | grep -qxE 'ml-nginx|ml-app-blue|ml-app-green'; then
  die "컨테이너 nginx·앱이 이미 떠 있다(이미 전환했거나 지난 시도가 남았다: docker ps)"
fi
port="$(sed -n 's/^[[:space:]]*server[[:space:]]\{1,\}127\.0\.0\.1:\([0-9]\{1,\}\);.*$/\1/p' "$HOST_UPSTREAM" 2>/dev/null | head -n 1)"
case "$port" in
  8083) OLD_SLOT=blue ;;
  8084) OLD_SLOT=green ;;
  *) die "호스트 업스트림($HOST_UPSTREAM)에서 살아 있는 슬롯을 모르겠다: '${port:-없음}'" ;;
esac
systemctl is-active --quiet "musicletter@$OLD_SLOT" || die "musicletter@$OLD_SLOT 이 떠 있지 않다"
REDIS_DB="$(env_value "$APP_ENV" ML_REDIS_DB)"
REDIS_DB="${REDIS_DB:-0}"
[[ "$REDIS_DB" =~ ^[0-9]+$ ]] || die "ML_REDIS_DB 가 숫자가 아니다"
tables="$(target_mysql -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DB'")"
if [ "$tables" != 0 ]; then
  if [ "$RESET_TARGET" = --reset-target ]; then
    echo "ml-mysql 의 $DB 를 비운다(--reset-target)"
    target_mysql -e "DROP DATABASE $DB; CREATE DATABASE $DB CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
  else
    die "ml-mysql 의 $DB 에 표가 이미 $tables 개 있다(다시 하려면 --reset-target)"
  fi
fi
echo "호스트 활성 슬롯: $OLD_SLOT, Redis DB: $REDIS_DB, 이미지: $IMAGE"

STOPPED=""
rollback() {
  local rc=$?
  if [ -z "$STOPPED" ]; then
    exit "$rc"
  fi
  echo >&2
  echo "== 되돌리기(호스트 구성으로)" >&2
  compose stop -t 20 nginx app-blue >/dev/null 2>&1 || true
  systemctl enable --now nginx >/dev/null 2>&1 || true
  systemctl start "musicletter@$OLD_SLOT" || true
  if wait_url http://127.0.0.1:8080/healthz 45; then
    echo "ROLLBACK OK: 호스트 nginx·musicletter@$OLD_SLOT 가 다시 서비스한다(호스트 DB 는 그대로)" >&2
  else
    echo "ROLLBACK FAILED: 8080 이 답하지 않는다(systemctl status nginx musicletter@$OLD_SLOT)" >&2
  fi
  exit "$rc"
}
trap rollback EXIT

step "쓰기 정지: musicletter@$OLD_SLOT 정지(여기부터 서비스가 멈춘다)"
STOPPED=1
START_TS=$(date +%s)
systemctl stop musicletter@blue musicletter@green

step "호스트 MySQL 덤프 → ml-mysql 적재"
install -d -m 700 "$BACKUP_DIR"
DUMP="$BACKUP_DIR/ml-cutover-$(date +%F-%H%M%S).sql.gz"
mysqldump --single-transaction --routines --no-tablespaces --set-gtid-purged=OFF "$DB" | gzip > "$DUMP"
[[ "$(gzip -dc "$DUMP" | tail -n 1)" == "-- Dump completed"* ]] || die "덤프가 끝까지 받아지지 않았다($DUMP)"
echo "덤프 보관: $DUMP"
gzip -dc "$DUMP" | target_mysql "$DB"

step "표마다 행 수 비교"
mismatch=0
for t in $(mysql -N -e "SELECT table_name FROM information_schema.tables WHERE table_schema='$DB' AND table_type='BASE TABLE' ORDER BY 1"); do
  src="$(mysql -N -e "SELECT COUNT(*) FROM \`$DB\`.\`$t\`")"
  dst="$(target_mysql -e "SELECT COUNT(*) FROM \`$DB\`.\`$t\`")"
  printf '  %-34s host=%-8s container=%s\n' "$t" "$src" "$dst"
  [ "$src" = "$dst" ] || mismatch=1
done
[ "$mismatch" = 0 ] || die "행 수가 다른 표가 있다"

step "Redis ml:* 키 → ml-redis (MIGRATE COPY, TTL 유지)"
mapfile -t keys < <(redis-cli -n "$REDIS_DB" --scan --pattern 'ml:*')
echo "호스트 키 ${#keys[@]}개"
if [ "${#keys[@]}" -gt 0 ]; then
  OPS_PASS="$(docker exec ml-redis printenv REDISCLI_AUTH)"
  # 비밀번호가 명령줄(ps)에 나오지 않게 명령은 stdin 으로 넘긴다. 키는 50개씩.
  for ((i = 0; i < ${#keys[@]}; i += 50)); do
    printf 'MIGRATE %s 6379 "" %s 5000 COPY REPLACE AUTH2 ml-ops %s KEYS' "$TARGET_REDIS_IP" "$REDIS_DB" "$OPS_PASS"
    printf ' "%s"' "${keys[@]:i:50}"
    printf '\n'
  # NOKEY: 그 묶음의 키가 그사이 만료돼 하나도 없을 때(정상).
  done | redis-cli -n "$REDIS_DB" | grep -vxE 'OK|NOKEY' && die "MIGRATE 가 OK 가 아닌 답을 줬다" || true
  unset OPS_PASS
fi
moved="$(target_redis -n "$REDIS_DB" --scan --pattern 'ml:*' | wc -l)"
echo "ml-redis 키 $moved개"
[ "$moved" -ge "${#keys[@]}" ] || die "옮긴 키 수가 모자란다"

step "슬롯 기록·업스트림 → ml-app-blue 기동"
install -d -m 750 "$SLOTS/blue" "$RELEASES"
echo "$IMAGE" > "$SLOTS/blue/IMAGE"
printf 'server 172.31.240.21:8083;\n' > "$UPSTREAM.tmp" && chmod 644 "$UPSTREAM.tmp" && mv -f "$UPSTREAM.tmp" "$UPSTREAM"
compose up -d --no-deps app-blue
wait_url http://127.0.0.1:8083/healthz 60 || die "ml-app-blue 가 healthy 가 되지 않았다(docker logs --tail 100 ml-app-blue)"

step "앞단 교체: 호스트 nginx → ml-nginx"
systemctl disable --now nginx
compose up -d --no-deps nginx
wait_url http://127.0.0.1:8080/healthz 15 || die "ml-nginx(127.0.0.1:8080)가 답하지 않는다"

step "마무리"
systemctl disable musicletter@blue musicletter@green >/dev/null 2>&1 || true
echo "$IMAGE" > "$RELEASES/CURRENT"
echo "$IMAGE" > "$RELEASES/HISTORY"
STOPPED=""
trap - EXIT
echo "CUTOVER OK: $IMAGE on blue, 정지 시간 약 $(( $(date +%s) - START_TS ))초"
echo "다음: group_vars 의 ml_runtime 을 docker 로 바꿔 플레이북을 다시 돌리고, Deploy 워크플로를 켠다(README \"컨테이너 전환\")."
