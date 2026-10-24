#!/bin/bash
# cutover-to-docker.sh 를 Linux Docker 에서 "전환 전 서버"를 흉내 내어 돌린다.
#   bash deploy/test/cutover-test.sh          # 저장소 루트에서. 버리는 DinD 컨테이너 안에서 돈다
#
# 흉내: 호스트 MySQL 8.0·Redis 7.0(컨테이너 host-mysql·host-redis 를 127.0.0.1 에 게시), 예전 앱(old-app, 같은 이미지를 prod
# 프로필로)이 Flyway 로 만든 스키마와 ml:* 키, 호스트 nginx(host-nginx 가 127.0.0.1:8080). systemctl·mysqldump·mysql·redis-cli 는
# 이 컨테이너들을 다루는 가짜 명령으로 둔다. 실제 ml-mysql·ml-redis·ml-app-blue·ml-nginx 는 deploy/docker/compose.yml 그대로.
# 보는 것: ① 새 앱이 뜨지 못하면 되돌려 예전 앱이 8080 을 다시 맡는다, ② --reset-target 으로 다시 하면 성공하고
#   행 수·키(TTL 포함)가 옮겨지며 8080 은 ml-nginx 가, 예전 앱·호스트 nginx 는 멈춘 채다.
# 필요한 것: Docker, build/libs/musicletter.jar(./gradlew bootJar).
set -euo pipefail

if [ "${ML_STACK_TEST_DISPOSABLE:-}" != 1 ]; then
  root=$(cd "$(dirname "$0")/../.." && pwd)
  [ -f "$root/build/libs/musicletter.jar" ] || { echo "build/libs/musicletter.jar 가 없다(./gradlew bootJar)" >&2; exit 2; }
  mount=$( (cd "$root" && pwd -W 2>/dev/null) || echo "$root")
  name="ml-cutover-test-$$"
  trap 'docker rm -f "$name" >/dev/null 2>&1 || true' EXIT
  MSYS_NO_PATHCONV=1 docker run -d --privileged --name "$name" -v "$mount:/src:ro" \
    -e ML_STACK_TEST_DISPOSABLE=1 docker:27-dind >/dev/null
  for _ in $(seq 1 60); do docker exec "$name" docker info >/dev/null 2>&1 && break; sleep 1; done
  docker exec "$name" apk add --no-cache bash curl >/dev/null
  MSYS_NO_PATHCONV=1 docker exec -e ML_STACK_TEST_DISPOSABLE=1 -e SRC=/src "$name" bash /src/deploy/test/cutover-test.sh
  exit $?
fi

SRC=${SRC:-/src}
TAG=0123456789ab
IMAGE=ghcr.io/minjae5024/music-letter:$TAG
pass=0
fail=0
ok() { pass=$((pass + 1)); echo "ok - $1"; }
no() { fail=$((fail + 1)); echo "not ok - $1"; }
expect() { local d=$1; shift; if "$@"; then ok "$d"; else no "$d"; fi; }
rand() { head -c 32 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c "${1:-32}"; }
wait_ok() { for _ in $(seq 1 "$2"); do curl -fsS --max-time 2 "$1" 2>/dev/null | grep -q '"status":"ok"' && return 0; sleep 2; done; return 1; }

echo "# 이미지"
docker build -q -t "$IMAGE" -f "$SRC/Dockerfile" "$SRC" >/dev/null

echo "# 컨테이너 스택 준비(Ansible docker·stack 역할 흉내: MySQL·Redis 는 빈 채로)"
addgroup -S -g 984 musicletter && adduser -S -u 997 -G musicletter -H musicletter
install -d -m 750 -o 997 -g 984 /var/log/musicletter /var/lib/musicletter
install -m 640 -o 997 -g 984 "$SRC/deploy/banned-words.example.txt" /var/lib/musicletter/banned-words.txt
install -d /opt/musicletter/docker/nginx /opt/musicletter/docker/redis /opt/musicletter/nginx-upstream /etc/musicletter /etc/nginx
cp "$SRC/deploy/docker/compose.yml" /opt/musicletter/docker/
cp "$SRC/deploy/docker/nginx/musicletter.conf" /opt/musicletter/docker/nginx/
cp "$SRC/deploy/cutover-to-docker.sh" /opt/musicletter/ && chmod 755 /opt/musicletter/cutover-to-docker.sh
printf 'ML_UID=997\nML_GID=984\n' > /opt/musicletter/docker/.env
ROOT_PW=$(rand) DB_PW=$(rand) REDIS_PW=$(rand) OPS_PW=$(rand) HOST_ROOT_PW=$(rand)
printf 'MYSQL_ROOT_PASSWORD=%s\n' "$ROOT_PW" > /etc/musicletter/mysql.env
printf 'REDISCLI_AUTH=%s\n' "$OPS_PW" > /etc/musicletter/redis.env
sed -e "s/<앱 비밀번호>/$REDIS_PW/" -e "s/<운영 비밀번호>/$OPS_PW/" "$SRC/deploy/docker/redis/redis.conf.example" \
  > /opt/musicletter/docker/redis/redis.conf
chown 999:1000 /opt/musicletter/docker/redis/redis.conf && chmod 600 /opt/musicletter/docker/redis/redis.conf && chmod 700 /opt/musicletter/docker/redis
cat > /etc/musicletter.env <<EOF
ML_BASE_URL=https://ml.example.test
ML_CONTACT_EMAIL=contact@example.test
ML_OPERATOR_NAME=전환 시험 운영자
ML_DB_URL=jdbc:mysql://127.0.0.1:3306/musicletter
ML_DB_USER=musicletter
ML_DB_PASSWORD=$DB_PW
ML_REDIS_HOST=127.0.0.1
ML_REDIS_PORT=6379
ML_REDIS_DB=2
ML_REDIS_USER=musicletter
ML_REDIS_PASSWORD=$REDIS_PW
ML_YT_API_KEY=cutover-test-not-a-key
ML_OAUTH_GOOGLE_ID=cutover-test-id
ML_OAUTH_GOOGLE_SECRET=cutover-test-secret
ML_MAIL_MODE=log
ML_CRYPTO_KEY=$(rand 48)
ML_HASH_PEPPER=$(rand 48)
ML_SENDER_COOKIE_KEY=$(rand 48)
ML_DISCORD_WEBHOOK_URL=https://discord.invalid/api/webhooks/0/cutover-test
ML_BANNED_WORDS_FILE=/var/lib/musicletter/banned-words.txt
ML_CARD_CACHE_DIR=/var/lib/musicletter/cards
EOF
echo "server 172.31.240.21:8083;" > /opt/musicletter/nginx-upstream/upstream.conf
cd /opt/musicletter/docker
docker compose up -d --wait mysql redis >/dev/null 2>&1
docker exec -i ml-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot' <<SQL
CREATE DATABASE IF NOT EXISTS musicletter CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS 'musicletter'@'172.31.240.%' IDENTIFIED BY '$DB_PW';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, DROP, REFERENCES ON musicletter.* TO 'musicletter'@'172.31.240.%';
SQL

echo "# 전환 전 서버 흉내(호스트 MySQL 8.0·Redis 7.0, 예전 앱, 호스트 nginx)"
docker network create hostnet >/dev/null
docker run -d --name host-mysql --network hostnet -p 127.0.0.1:3306:3306 -e MYSQL_ROOT_PASSWORD="$HOST_ROOT_PW" \
  -e MYSQL_DATABASE=musicletter -e MYSQL_USER=musicletter -e MYSQL_PASSWORD="$DB_PW" mysql:8.0 \
  --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci >/dev/null
docker run -d --name host-redis --network hostnet -p 127.0.0.1:6379:6379 redis:7.0-alpine \
  redis-server --user default on nopass '~*' '&*' '+@all' --user musicletter on ">$REDIS_PW" '~ml:*' '+@all' >/dev/null
# 실서버의 호스트 Redis 는 브리지(172.31.240.0/24)로 ml-redis 에 닿는다. 흉내에서는 host-redis 를 ml 네트워크에도 붙인다.
docker network connect ml host-redis
for _ in $(seq 1 60); do docker exec host-mysql mysqladmin ping -uroot -p"$HOST_ROOT_PW" --silent 2>/dev/null && break; sleep 2; done
sleep 5
docker run -d --name old-app --network hostnet --env-file /etc/musicletter.env --user 997:984 \
  -v /var/log/musicletter:/var/log/musicletter -v /var/lib/musicletter:/var/lib/musicletter \
  -e ML_DB_URL='jdbc:mysql://host-mysql:3306/musicletter?connectionTimeZone=UTC&characterEncoding=UTF-8' \
  -e ML_REDIS_HOST=host-redis -e ML_PORT=8083 -e ML_MANAGEMENT_PORT=9083 \
  "$IMAGE" --spring.profiles.active=prod >/dev/null
cat > /tmp/host-nginx.conf <<'EOF'
server { listen 8080; location / { proxy_pass http://old-app:8083; proxy_set_header Host $http_host; } }
EOF
docker run -d --name host-nginx --network hostnet -p 127.0.0.1:8080:8080 -v /tmp/host-nginx.conf:/etc/nginx/conf.d/default.conf:ro \
  nginx:1.27-alpine >/dev/null
echo "server 127.0.0.1:8083;" > /etc/nginx/musicletter-upstream.conf
wait_ok http://127.0.0.1:8080/healthz 90 || { echo "예전 앱이 뜨지 않았다"; docker logs --tail 50 old-app; exit 1; }
docker exec host-redis redis-cli -n 2 SET ml:test:session abc EX 3600 >/dev/null
docker exec host-redis redis-cli -n 2 SET ml:test:counter 7 >/dev/null
docker exec host-redis redis-cli -n 2 SET other:not-ours 1 >/dev/null
host_keys=$(docker exec host-redis redis-cli -n 2 --scan --pattern 'ml:*' | wc -l)

echo "# 가짜 systemctl·mysqldump·mysql·redis-cli(호스트 명령)"
cat > /usr/local/bin/systemctl <<'EOF'
#!/bin/bash
# musicletter@<슬롯> → old-app 컨테이너, nginx → host-nginx 컨테이너.
args=("$@"); now=0; verb=""; units=()
for a in "${args[@]}"; do case "$a" in --now) now=1 ;; --quiet|-q) ;; *) if [ -z "$verb" ]; then verb=$a; else units+=("$a"); fi ;; esac; done
target() { case "$1" in musicletter@*) echo old-app ;; nginx) echo host-nginx ;; esac; }
for u in "${units[@]}"; do
  c=$(target "$u")
  case "$verb" in
    is-active) [ "$(docker inspect -f '{{.State.Running}}' "$c" 2>/dev/null)" = true ] || exit 3 ;;
    stop) docker stop -t 10 "$c" >/dev/null 2>&1 || true ;;
    start) docker start "$c" >/dev/null ;;
    disable) [ "$now" = 1 ] && docker stop -t 10 "$c" >/dev/null 2>&1 || true ;;
    enable) [ "$now" = 1 ] && docker start "$c" >/dev/null || true ;;
  esac
done
EOF
cat > /usr/local/bin/mysqldump <<EOF
#!/bin/bash
exec docker exec -i -e MYSQL_PWD='$HOST_ROOT_PW' host-mysql mysqldump -uroot "\$@"
EOF
cat > /usr/local/bin/mysql <<EOF
#!/bin/bash
exec docker exec -i -e MYSQL_PWD='$HOST_ROOT_PW' host-mysql mysql -uroot "\$@"
EOF
cat > /usr/local/bin/redis-cli <<'EOF'
#!/bin/bash
exec docker exec -i host-redis redis-cli "$@"
EOF
chmod +x /usr/local/bin/systemctl /usr/local/bin/mysqldump /usr/local/bin/mysql /usr/local/bin/redis-cli

echo "# ① 새 앱이 뜨지 못하는 전환 → 되돌리기"
docker exec -i ml-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot' <<< "ALTER USER 'musicletter'@'172.31.240.%' IDENTIFIED BY 'wrong-password';"
set +e
out=$(/opt/musicletter/cutover-to-docker.sh "$TAG" 2>&1)
rc=$?
set -e
echo "$out" | sed 's/^/    /' | tail -12
expect "실패하면 0 이 아닌 값으로 끝난다" test "$rc" -ne 0
expect "ROLLBACK OK 를 알린다" grep -q 'ROLLBACK OK' <<<"$out"
expect "되돌린 뒤 8080 은 다시 예전 앱이 맡는다" wait_ok http://127.0.0.1:8080/healthz 10
expect "ml-nginx·ml-app-blue 는 멈춰 있다" sh -c "! docker ps --format '{{.Names}}' | grep -qxE 'ml-nginx|ml-app-blue'"
expect "호스트 DB 는 그대로다(예전 앱이 계속 쓴다)" test "$(docker exec host-redis redis-cli -n 2 GET ml:test:counter)" = 7

echo "# ② 고친 뒤 --reset-target 으로 다시"
docker exec -i ml-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot' <<< "ALTER USER 'musicletter'@'172.31.240.%' IDENTIFIED BY '$DB_PW';"
docker rm -f ml-app-blue >/dev/null 2>&1 || true
set +e
out=$(/opt/musicletter/cutover-to-docker.sh "$TAG" 2>&1)
rc=$?
set -e
echo "$out" | sed 's/^/    /' | tail -25
retry_without_reset=$(grep -c 'reset-target' <<<"$out" || true)
if [ "$rc" -ne 0 ] && [ "$retry_without_reset" -gt 0 ]; then
  ok "표가 남은 대상에는 --reset-target 없이 다시 하지 않는다"
  set +e
  out=$(/opt/musicletter/cutover-to-docker.sh "$TAG" --reset-target 2>&1)
  rc=$?
  set -e
  echo "$out" | sed 's/^/    /' | tail -25
else
  no "표가 남은 대상에는 --reset-target 없이 다시 하지 않는다(rc=$rc)"
fi
expect "CUTOVER OK" grep -q 'CUTOVER OK' <<<"$out"
expect "표마다 행 수가 같다(비교 줄이 있다)" grep -q 'flyway_schema_history' <<<"$out"
expect "8080 은 ml-nginx 가 맡는다" sh -c "docker ps --format '{{.Names}} {{.Ports}}' | grep -q '^ml-nginx .*127.0.0.1:8080'"
expect "8080 /healthz ok" wait_ok http://127.0.0.1:8080/healthz 10
expect "예전 앱과 호스트 nginx 는 멈춰 있다" sh -c "! docker ps --format '{{.Names}}' | grep -qxE 'old-app|host-nginx'"
moved=$(docker exec ml-redis redis-cli --user ml-ops --no-auth-warning -n 2 --scan --pattern 'ml:*' | wc -l)
expect "ml:* 키가 모두 옮겨졌다($host_keys → $moved)" test "$moved" -ge "$host_keys"
ttl=$(docker exec ml-redis redis-cli --user ml-ops --no-auth-warning -n 2 TTL ml:test:session)
expect "TTL 이 남아 있다($ttl)" test "$ttl" -gt 0
other=$(docker exec ml-redis redis-cli --user ml-ops --no-auth-warning -n 2 EXISTS other:not-ours)
expect "ml:* 밖의 키는 옮기지 않는다" test "$other" = 0
expect "슬롯 기록(slots/blue/IMAGE)" test "$(cat /opt/musicletter/slots/blue/IMAGE)" = "$IMAGE"
expect "판 기록(releases/CURRENT)" test "$(cat /opt/musicletter/releases/CURRENT)" = "$IMAGE"
expect "덤프를 보관했다" sh -c 'ls /var/backups/musicletter-cutover/ml-cutover-*.sql.gz >/dev/null'
flyway=$(docker exec ml-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -N -e "SELECT COUNT(*) FROM musicletter.flyway_schema_history WHERE success=1"')
expect "ml-mysql 에 Flyway 기록이 옮겨졌다($flyway)" test "$flyway" -ge 7

echo
echo "pass=$pass fail=$fail"
[ "$fail" -eq 0 ]
