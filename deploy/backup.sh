#!/usr/bin/env bash
# 매일 03:30 root cron: 30 3 * * * /opt/musicletter/backup.sh
# 배포 직전에는 deploy.sh 가 "backup.sh pre-deploy" 로 부른다(ml-pre-deploy-<날짜>-<시각>.sql.gz).
#
# daily(기본): musicletter 스키마를 덤프해 /var/backups/musicletter 에 7일 둔다. 덤프와 운영 금칙어 파일
#   (/var/lib/musicletter/banned-words.txt, 있으면)을 age 공개키로 암호화해 rclone 으로 Google Drive 에 올리고,
#   30일 지난 사본은 지운다(휴지통에 남기지 않는다). 성공하면 dead-man 핑(선택), 실패하면 디스코드로 알린다.
# pre-deploy: 덤프만 로컬에 남기고 올리지 않는다. 마이그레이션 실패 때 몇 분 안에 쓰는 복구용이고,
#   Google 쪽 장애나 설정 누락으로 배포가 막히지 않게 한다. 덤프가 실패하면 0 이 아닌 값으로 끝나
#   deploy.sh 가 아무것도 바꾸지 않고 멈춘다.
# Redis는 세션·캐시·카운터뿐이라 백업하지 않는다(ml-redis 는 AOF 로 재시작을 견딘다). 복원 절차는 README "백업 복원".
#
# 설정: /etc/musicletter-backup.env(root:root 600, 예시 deploy/backup.env.example). 디스코드 웹훅은
# /etc/musicletter.env 의 ML_DISCORD_WEBHOOK_URL 을 같이 쓴다. 두 파일 모두 source 하지 않고 필요한 키만 읽는다
# (비밀번호의 $·` 가 셸로 해석되지 않게). 웹훅·핑 주소는 curl 명령줄에 넣지 않고 표준 입력의 설정으로 넘긴다
# (명령줄 인자는 ps 로 다른 사용자에게 보인다). 로그(journalctl -t musicletter-backup)에도 주소를 남기지 않는다.
set -euo pipefail

DIR=/var/backups/musicletter
APP_ENV=/etc/musicletter.env
BACKUP_ENV=/etc/musicletter-backup.env
BANNED=/var/lib/musicletter/banned-words.txt
MYSQL_CONTAINER=ml-mysql
CURRENT_RELEASE=/opt/musicletter/releases/CURRENT
LOCAL_DAYS=7
REMOTE_DAYS=30

MODE="${1:-daily}"
DAY="$(date +%F)"
case "$MODE" in
  daily) NAME="ml-$DAY.sql.gz" ;;
  pre-deploy) NAME="ml-pre-deploy-$(date +%F-%H%M%S).sql.gz" ;;
  *)
    echo "usage: backup.sh [pre-deploy]" >&2
    exit 2
    ;;
esac

STAGE=start
TMP=""
WORK=""

log() {
  echo "backup: $*" >&2
  logger -t musicletter-backup -- "$*" 2>/dev/null || true
}

# 파일에서 KEY=값 한 줄의 값만 꺼낸다(같은 키는 마지막 줄, 양끝 따옴표는 벗긴다). 없으면 빈 값.
env_value() {
  local file="$1" key="$2" line
  if [ ! -r "$file" ]; then
    return 0
  fi
  line="$(grep -E "^${key}=" "$file" | tail -n 1 || true)"
  line="${line#*=}"
  line="${line%$'\r'}"
  if [ "${#line}" -ge 2 ]; then
    if [[ "$line" == \"*\" || "$line" == \'*\' ]]; then
      line="${line:1:${#line}-2}"
    fi
  fi
  printf '%s' "$line"
}

# 주소를 curl 설정(표준 입력)으로 넘겨 부른다. 나머지 인자는 curl 에 그대로 간다.
curl_url() {
  local url="$1"
  shift
  case "$url" in
    https://*) ;;
    *) log "refusing non-https url"; return 1 ;;
  esac
  case "$url" in
    *'"'* | *'\'* | *$'\n'*) log "refusing url with quote, backslash or newline"; return 1 ;;
  esac
  printf 'url = "%s"\n' "$url" | curl -fsS --max-time 10 --retry 1 -o /dev/null -K - "$@"
}

notify_failure() {
  local url msg
  url="$(env_value "$APP_ENV" ML_DISCORD_WEBHOOK_URL)"
  if [ -z "$url" ]; then
    log "ML_DISCORD_WEBHOOK_URL is empty, failure not sent to discord"
    return 0
  fi
  # 메시지에는 정해진 낱말만 넣는다(JSON 으로 그대로 감싸도 되게).
  msg="[백업 실패] ${MODE} ${NAME} 단계: ${STAGE} (exit $1). 서버에서 journalctl -t musicletter-backup 을 봐 주세요."
  curl_url "$url" -H 'Content-Type: application/json' \
    --data-binary "{\"content\":\"${msg}\",\"allowed_mentions\":{\"parse\":[]}}" \
    || log "discord notify failed"
}

on_exit() {
  local rc=$?
  set +e
  if [ -n "$TMP" ]; then
    rm -f "$TMP"
  fi
  if [ -n "$WORK" ]; then
    rm -rf "$WORK"
  fi
  if [ "$rc" -ne 0 ]; then
    log "FAILED mode=${MODE} stage=${STAGE} exit=${rc}"
    notify_failure "$rc"
  fi
  exit "$rc"
}
trap on_exit EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

umask 077
mkdir -p "$DIR"
chmod 700 "$DIR"

# daily 끼리 겹치지 않게 한다(업로드가 늦어 다음 실행과 만날 때). pre-deploy 는 기다리지 않는다.
if [ "$MODE" = daily ]; then
  STAGE=lock
  exec 9>"$DIR/.backup.lock"
  if ! flock -n 9; then
    log "another daily backup is running"
    exit 1
  fi
fi

# 덤프는 임시 이름으로 받고, 끝까지 받았을 때만 이름을 바꾼다(반쪽 파일이 백업처럼 남지 않게).
# pipefail 로 mysqldump 실패도 잡고, 압축이 온전한지와 마지막 줄(-- Dump completed)까지 확인한다.
STAGE=dump
TMP="$DIR/.$NAME.tmp"
# 전환(cutover-to-docker.sh) 뒤에는 MySQL 이 컨테이너(ml-mysql)다. 루트 비밀번호는 그 컨테이너의 환경(MYSQL_ROOT_PASSWORD)에
# 있고, 명령줄(-p)이 아니라 MYSQL_PWD 로 넘긴다(컨테이너 프로세스의 인자는 호스트 ps 에 보인다).
# 전환 전(지금 판이 컨테이너 이미지가 아니면)에는 데이터가 아직 호스트 MySQL 에 있다. 플레이북이 이 스크립트를 먼저 깔아도
# 빈 ml-mysql 을 백업하지 않게 호스트에서 뜬다(auth_socket, root).
if grep -q '^ghcr\.io/' "$CURRENT_RELEASE" 2>/dev/null; then
  docker exec "$MYSQL_CONTAINER" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot --single-transaction --routines --no-tablespaces musicletter' \
    | gzip > "$TMP"
else
  mysqldump --single-transaction --routines --no-tablespaces musicletter | gzip > "$TMP"
fi
gzip -t "$TMP"
last="$(gzip -dc "$TMP" | tail -n 1)"
if [[ "$last" != "-- Dump completed"* ]]; then
  log "dump does not end with '-- Dump completed'"
  exit 1
fi
mv -f "$TMP" "$DIR/$NAME"
TMP=""

BANNED_COPY=""
if [ "$MODE" = daily ] && [ -f "$BANNED" ]; then
  STAGE=banned-words
  TMP="$DIR/.banned-words-$DAY.txt.tmp"
  # cp -p 는 원본의 오래된 수정 시각을 옮겨 바로 아래 정리에 지워지므로 쓰지 않는다.
  install -m 600 "$BANNED" "$TMP"
  BANNED_COPY="$DIR/banned-words-$DAY.txt"
  mv -f "$TMP" "$BANNED_COPY"
  TMP=""
fi

# 만든 지 7일(분 단위)이 지난 것을 지운다. -mtime +7 은 날 수를 내림해 8일째에야 지우므로 쓰지 않는다
# (처리방침의 "서버 7일"과 맞춘다).
STAGE=prune-local
LOCAL_MINUTES=$((LOCAL_DAYS * 24 * 60))
find "$DIR" -maxdepth 1 -name 'ml-*.sql.gz' -mmin +"$LOCAL_MINUTES" -delete
find "$DIR" -maxdepth 1 -name 'banned-words-*.txt' -mmin +"$LOCAL_MINUTES" -delete
find "$DIR" -maxdepth 1 -name '.*.tmp' -mmin +1440 -delete

if [ "$MODE" = pre-deploy ]; then
  log "OK $NAME (local only)"
  exit 0
fi

STAGE=config
RECIPIENT="$(env_value "$BACKUP_ENV" ML_BACKUP_AGE_RECIPIENT)"
DEST="$(env_value "$BACKUP_ENV" ML_BACKUP_RCLONE_DEST)"
DEST="${DEST%/}"
PING_URL="$(env_value "$BACKUP_ENV" ML_BACKUP_PING_URL)"
if ! [[ "$RECIPIENT" =~ ^age1[0-9a-z]+$ ]]; then
  log "ML_BACKUP_AGE_RECIPIENT in $BACKUP_ENV is not an age public key (age1...)"
  exit 1
fi
# 리모트 이름이 없으면 rclone 이 서버의 로컬 폴더로 복사하므로 막는다.
if ! [[ "$DEST" =~ ^[A-Za-z0-9_-]+: ]]; then
  log "ML_BACKUP_RCLONE_DEST in $BACKUP_ENV must look like <remote>:<folder>"
  exit 1
fi
for tool in age rclone curl; do
  if ! command -v "$tool" >/dev/null; then
    log "$tool is not installed"
    exit 1
  fi
done

# 공개키로 암호화한다(서버에는 복호화 키가 없다). 결과 머리글이 age 암호문인지 확인한 것만 올린다.
encrypt() {
  age -r "$RECIPIENT" -o "$2" "$1"
  [ "$(head -c 21 "$2" | tr -d '\000')" = "age-encryption.org/v1" ]
}

STAGE=encrypt
WORK="$(mktemp -d "$DIR/.offsite.XXXXXX")"
encrypt "$DIR/$NAME" "$WORK/$NAME.age"
if [ -n "$BANNED_COPY" ]; then
  encrypt "$BANNED_COPY" "$WORK/banned-words-$DAY.txt.age"
fi

# 올리는 것은 $WORK 의 .age 파일뿐이다(평문 덤프는 서버 밖으로 나가지 않는다).
STAGE=upload
rclone copyto "$WORK/$NAME.age" "$DEST/$NAME.age"
if [ -n "$BANNED_COPY" ]; then
  rclone copyto "$WORK/banned-words-$DAY.txt.age" "$DEST/banned-words-$DAY.txt.age"
fi

# 오늘 사본이 올라간 뒤에만 지운다(업로드가 계속 실패해도 남은 사본을 모두 지우지 않게).
# Google Drive 는 지운 파일을 휴지통에 30일 더 두므로 휴지통을 거치지 않는다(처리방침의 30일과 맞춘다).
STAGE=prune-remote
rclone delete "$DEST" --max-depth 1 --min-age "${REMOTE_DAYS}d" \
  --include 'ml-*.age' --include 'banned-words-*.age' --drive-use-trash=false

STAGE=ping
if [ -n "$PING_URL" ]; then
  curl_url "$PING_URL" || log "dead-man ping failed"
fi

STAGE=done
log "OK $NAME uploaded"
