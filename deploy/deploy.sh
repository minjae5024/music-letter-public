#!/usr/bin/env bash
# 서버에서 root 로 실행한다(sudoers 에 이 스크립트만 NOPASSWD 허용: deploy/sudoers-musicletter.example).
# 배포 사용자가 쓸 수 있는 곳은 incoming/ 뿐이고, 이 스크립트와 slots/·releases/ 는 root 소유다.
#
# 사용법
#   deploy.sh [커밋]    GitHub Actions 가 incoming/musicletter.jar.new 를 올린 뒤 부른다. 커밋은 판 이름과 슬롯 기록에만 쓴다.
#   deploy.sh rollback  쉬고 있는 슬롯(바로 전 판)을 띄워 되돌린다(헬스는 통과했지만 화면이 깨졌을 때 등).
#
# 블루그린: 앱 인스턴스 둘(musicletter@blue, musicletter@green; 포트는 /etc/musicletter/<슬롯>.env) 중 하나만 살아 있고,
# nginx(127.0.0.1:8080)가 /etc/nginx/musicletter-upstream.conf 한 줄("server 127.0.0.1:<포트>;")로 살아 있는 쪽에 보낸다.
# 배포 순서: 올라온 파일 검사 → 살아 있는 슬롯 확인(업스트림 파일; 없으면 첫 배포로 blue) → 배포 직전 DB 덤프(실패하면
#   아무것도 바꾸지 않고 멈춤) → releases/ 에 판 저장 → 쉬는 슬롯에 jar 설치 → 그 슬롯 재시작 → 그 슬롯 포트의 /healthz 를
#   60초 확인(실패하면 그 슬롯만 끄고 DEPLOY FAILED, 살아 있는 슬롯은 그대로) → 업스트림 파일을 새 슬롯으로 → nginx -t
#   → nginx -s reload → 8080 의 /healthz 확인 → 옛 슬롯 종료(앱이 진행 중인 요청을 마무리한다) → DEPLOY OK.
# 옛 슬롯의 jar 는 그대로 남아 rollback 후보가 된다. 바꾸는 동안 인스턴스 둘이 함께 떠서 메모리는 잠시 2배(MemoryMax 1G x 2)다.
# 새 jar 는 옛 인스턴스가 아직 요청을 받는 동안 Flyway 를 돌리므로 마이그레이션은 하위 호환으로 쓴다(README "DB 변경과 복구").
# 예약 잡은 두 인스턴스가 같이 돌아도 Redis 잡 락(JobLock)으로 하나만 실행된다.
# 판은 releases/musicletter-<UTC 시각>-<커밋>.jar 로 최근 3개를 남긴다(추적용). 실패한 판은 .failed 로 하나만 남긴다
# (남길 3개에 세지 않으므로, 망가진 판을 다시 배포해도 마지막 정상 판이 지워지지 않는다).
set -euo pipefail
# 판 이름 비교·정렬을 로캘과 상관없이 바이트 순서로 한다.
export LC_ALL=C

# 테스트(deploy/test/deploy-sh-test.sh)가 이 줄만 바꿔 임시 폴더 아래에서 돌린다.
ROOT=
APP_DIR="$ROOT/opt/musicletter"
NEW="$APP_DIR/incoming/musicletter.jar.new"
SLOTS="$APP_DIR/slots"
RELEASES="$APP_DIR/releases"
CURRENT="$RELEASES/CURRENT"
SLOT_ENV_DIR="$ROOT/etc/musicletter"
UPSTREAM="$ROOT/etc/nginx/musicletter-upstream.conf"
PROXY_HEALTH_URL=http://127.0.0.1:8080/healthz
KEEP=3

# 배포 두 개가 겹치지 않게 한다(Actions 와 손으로 하는 rollback).
exec 9>"$APP_DIR/.deploy.lock"
if ! flock -n 9; then
  echo "another deploy is running" >&2
  exit 1
fi

# /etc/musicletter/<슬롯>.env 의 숫자 값. 유닛 템플릿(musicletter@.service)도 같은 파일을 읽으므로 포트가 어긋나지 않는다.
slot_env() {
  local value
  value="$(sed -n "s/^$2=//p" "$SLOT_ENV_DIR/$1.env" 2>/dev/null | head -n 1)"
  if ! [[ "$value" =~ ^[0-9]+$ ]]; then
    echo "$2 is not set in $SLOT_ENV_DIR/$1.env" >&2
    return 1
  fi
  echo "$value"
}

BLUE_PORT="$(slot_env blue ML_PORT)"
GREEN_PORT="$(slot_env green ML_PORT)"
BLUE_MANAGEMENT_PORT="$(slot_env blue ML_MANAGEMENT_PORT)"
GREEN_MANAGEMENT_PORT="$(slot_env green ML_MANAGEMENT_PORT)"

port_of() {
  case "$1" in
    blue) echo "$BLUE_PORT" ;;
    green) echo "$GREEN_PORT" ;;
  esac
}

management_port_of() {
  case "$1" in
    blue) echo "$BLUE_MANAGEMENT_PORT" ;;
    green) echo "$GREEN_MANAGEMENT_PORT" ;;
  esac
}

other_slot() {
  case "$1" in
    blue) echo green ;;
    green) echo blue ;;
  esac
}

# 업스트림 파일이 가리키는 슬롯. 파일이 없거나 server 줄이 없으면 빈 줄. 모르는 포트면 실패(손으로 고친 파일을 덮어쓰지 않게).
upstream_slot() {
  local port
  if [ ! -f "$UPSTREAM" ]; then
    return 0
  fi
  port="$(sed -n 's/^[[:space:]]*server[[:space:]]\{1,\}127\.0\.0\.1:\([0-9]\{1,\}\);.*$/\1/p' "$UPSTREAM" | head -n 1)"
  case "$port" in
    "") ;;
    "$BLUE_PORT") echo blue ;;
    "$GREEN_PORT") echo green ;;
    *)
      echo "$UPSTREAM points at port $port, which is neither blue ($BLUE_PORT) nor green ($GREEN_PORT)" >&2
      return 1
      ;;
  esac
}

# 살아 있는 슬롯: 업스트림 파일이 가리키고 jar 도 있는 슬롯. 그 밖에는 빈 줄(첫 배포).
active_slot() {
  local slot
  slot="$(upstream_slot)" || return 1
  if [ -n "$slot" ] && [ -f "$SLOTS/$slot/musicletter.jar" ]; then
    echo "$slot"
  fi
}

slot_release() {
  cat "$SLOTS/$1/RELEASE" 2>/dev/null || echo unknown
}

# releases/ 의 판 이름(오래된 것부터). 이름 앞이 UTC 시각이라 이름 순서가 시간 순서다.
releases() {
  local f
  for f in "$RELEASES"/musicletter-*.jar; do
    if [ -e "$f" ]; then
      basename "$f"
    fi
  done | sort
}

# $1 의 /healthz 가 status ok 를 줄 때까지 2초마다 최대 $2 번 본다.
# if·|| 안에서 부르면 bash 가 set -e 를 끄므로, 이 아래 함수들은 실패를 반환값으로 직접 올린다.
wait_healthy() {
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

show_version() {
  # 127.0.0.1 관리 포트에서만 열린다. build.commit 이 그 슬롯에서 도는 판이다.
  curl -fsS --max-time 2 "http://127.0.0.1:$(management_port_of "$1")/actuator/info" || echo "(version unavailable)"
  echo
}

# 쉬는 슬롯 $1 에 releases/$2 를 넣고 커밋 $3 을 적는다. 그 슬롯에 있던 판은 .prev 로 두었다가
# 실패하면 unstage_jar 가 되돌린다(실패한 배포가 rollback 후보를 바꾸지 않게).
stage_jar() {
  local dir="$SLOTS/$1" f
  install -d -m 750 -o root -g musicletter "$SLOTS" "$dir" || return 1
  for f in musicletter.jar COMMIT RELEASE; do
    rm -f "$dir/$f.prev"
    if [ -f "$dir/$f" ]; then
      mv -f "$dir/$f" "$dir/$f.prev" || return 1
    fi
  done
  install -m 640 -o root -g musicletter "$RELEASES/$2" "$dir/musicletter.jar.tmp" || return 1
  mv -f "$dir/musicletter.jar.tmp" "$dir/musicletter.jar" || return 1
  echo "$3" > "$dir/COMMIT" || return 1
  echo "$2" > "$dir/RELEASE" || return 1
}

unstage_jar() {
  local dir="$SLOTS/$1" f
  for f in musicletter.jar COMMIT RELEASE; do
    rm -f "$dir/$f"
    if [ -f "$dir/$f.prev" ]; then
      mv -f "$dir/$f.prev" "$dir/$f"
    fi
  done
}

commit_stage() {
  rm -f "$SLOTS/$1"/*.prev
}

restore_upstream() {
  if [ -f "$UPSTREAM.prev" ]; then
    mv -f "$UPSTREAM.prev" "$UPSTREAM"
  else
    rm -f "$UPSTREAM"
  fi
}

# 업스트림 파일을 $1 포트로 바꾸고 nginx -t 가 통과하면 reload 한다. 검사나 reload 가 실패하면 파일을 되돌린다.
switch_upstream() {
  rm -f "$UPSTREAM.prev"
  if [ -f "$UPSTREAM" ]; then
    cp -p "$UPSTREAM" "$UPSTREAM.prev" || return 1
  fi
  printf 'server 127.0.0.1:%s;\n' "$1" > "$UPSTREAM.tmp" || return 1
  mv -f "$UPSTREAM.tmp" "$UPSTREAM" || return 1
  if ! nginx -t; then
    echo "nginx -t failed, upstream restored" >&2
    restore_upstream
    return 1
  fi
  if ! nginx -s reload; then
    echo "nginx reload failed, upstream restored" >&2
    restore_upstream
    return 1
  fi
  rm -f "$UPSTREAM.prev"
  echo "nginx now sends to 127.0.0.1:$1"
}

# 슬롯 $1 을 띄워 헬스를 보고, 통과하면 nginx 를 그쪽으로 돌린 뒤 옛 슬롯 $2(빈 값이면 없음)를 끈다.
# 헬스·nginx 검사가 실패하면 $1 만 끄고 1 을 돌려준다(살아 있는 슬롯은 손대지 않는다).
# 옛 슬롯을 끈 뒤에도 8080 이 답하지 않으면 옛 슬롯을 다시 띄워 되돌린다($3 이 비어 있을 때 한 번만).
activate() {
  local target="$1" old="$2" retry="${3:-}" port
  port="$(port_of "$target")"
  echo "starting musicletter@$target (port $port)"
  if ! systemctl restart "musicletter@$target"; then
    echo "systemctl restart musicletter@$target failed" >&2
    systemctl stop "musicletter@$target" || true
    return 1
  fi
  if ! wait_healthy "http://127.0.0.1:$port/healthz" 30; then
    echo "health check failed: musicletter@$target (journalctl -u musicletter@$target -n 100)" >&2
    systemctl stop "musicletter@$target" || true
    return 1
  fi
  if ! switch_upstream "$port"; then
    systemctl stop "musicletter@$target" || true
    return 1
  fi
  # reload 직후, 옛 슬롯이 아직 살아 있을 때 8080 을 본다(여기서 실패하면 되돌려도 서비스가 끊기지 않는다).
  if ! wait_healthy "$PROXY_HEALTH_URL" 5; then
    echo "nginx (8080) unhealthy after switching to $target, switching back" >&2
    if [ -n "$old" ]; then
      switch_upstream "$(port_of "$old")" || true
    fi
    systemctl stop "musicletter@$target" || true
    return 1
  fi
  if [ -n "$old" ]; then
    echo "stopping musicletter@$old (in-flight requests finish first)"
    systemctl stop "musicletter@$old" || true
    if ! wait_healthy "$PROXY_HEALTH_URL" 5; then
      echo "nginx (8080) unhealthy after stopping musicletter@$old" >&2
      if [ -z "$retry" ] && activate "$old" "$target" no-retry; then
        echo "ROLLBACK OK: $old is serving again" >&2
      else
        echo "ROLLBACK FAILED: neither slot answers on 8080 (systemctl status 'musicletter@*', nginx -t)" >&2
      fi
      return 1
    fi
    systemctl --quiet disable "musicletter@$old" || true
  fi
  # 재부팅 뒤 살아 있는 슬롯만 뜨게 한다(업스트림 파일도 그 슬롯을 가리킨 채 남는다).
  systemctl --quiet enable "musicletter@$target" || true
}

# 실패한 판을 releases 목록에서 뺀다(가장 최근 하나만 .failed 로 남긴다).
mark_failed() {
  rm -f "$RELEASES"/*.jar.failed
  if [ -f "$RELEASES/$1" ]; then
    mv -f "$RELEASES/$1" "$RELEASES/$1.failed"
  fi
}

# 최근 KEEP 개만 남긴다. 두 슬롯이 쓰는 판(RELEASE)과 CURRENT 는 지우지 않는다.
prune() {
  local keep f
  keep="$(cat "$CURRENT" "$SLOTS"/*/RELEASE 2>/dev/null || true)"
  releases | head -n -"$KEEP" | while read -r f; do
    if ! printf '%s\n' "$keep" | grep -qxF "$f"; then
      rm -f "$RELEASES/$f"
    fi
  done
}

deploy_new() {
  local commit="${1:-unknown}"
  if ! [[ "$commit" =~ ^[0-9a-f]{7,40}$ ]]; then
    commit=unknown
  fi

  # 일반 파일만 받는다(심볼릭 링크 거부). 크기와 zip 머리글(PK)로 jar 인지 확인한다.
  if [ -L "$NEW" ] || [ ! -f "$NEW" ]; then
    echo "no regular file at $NEW" >&2
    exit 1
  fi
  if [ "$(stat -c %s "$NEW")" -lt 1000000 ] || [ "$(head -c 2 "$NEW")" != "PK" ]; then
    echo "$NEW does not look like a jar" >&2
    exit 1
  fi

  local active target
  active="$(active_slot)"
  if [ -z "$active" ]; then
    target=blue
    echo "no active slot, first deploy goes to $target"
  else
    target="$(other_slot "$active")"
    echo "active slot is $active ($(slot_release "$active")), deploying to $target"
  fi

  # 마이그레이션이 데이터를 바꾸다 실패하면 이 덤프로 돌아간다. 덤프가 안 되면 배포하지 않는다.
  if ! "$APP_DIR/backup.sh" pre-deploy; then
    echo "pre-deploy DB dump failed, nothing changed" >&2
    exit 1
  fi

  local name
  name="musicletter-$(date -u +%Y%m%dT%H%M%SZ)-$commit.jar"
  install -d -m 750 -o root -g musicletter "$RELEASES"
  install -m 640 -o root -g musicletter "$NEW" "$RELEASES/$name"
  rm -f "$NEW"
  if ! stage_jar "$target" "$name" "$commit"; then
    unstage_jar "$target"
    mark_failed "$name"
    echo "DEPLOY FAILED: could not install $name into $target (active slot ${active:-none} untouched)" >&2
    exit 1
  fi

  if activate "$target" "$active"; then
    commit_stage "$target"
    echo "$name" > "$CURRENT"
    prune
    echo "DEPLOY OK $commit on $target ($name)"
    show_version "$target"
    exit 0
  fi

  unstage_jar "$target"
  mark_failed "$name"
  echo "DEPLOY FAILED: $name on $target (active slot ${active:-none} untouched)" >&2
  exit 1
}

manual_rollback() {
  local active target from to
  active="$(active_slot)"
  if [ -z "$active" ]; then
    echo "ROLLBACK FAILED: no active slot ($UPSTREAM)" >&2
    exit 1
  fi
  target="$(other_slot "$active")"
  if [ ! -f "$SLOTS/$target/musicletter.jar" ]; then
    echo "ROLLBACK FAILED: no previous jar in $SLOTS/$target" >&2
    exit 1
  fi
  from="$(slot_release "$active")"
  to="$(slot_release "$target")"
  echo "rolling back from $active ($from) to $target ($to)" >&2
  if activate "$target" "$active"; then
    if [ "$to" != unknown ]; then
      # 되돌린 뒤 다시 앞으로 온 경우: .failed 로 두었던 판을 정상 목록으로 되돌린다.
      if [ ! -f "$RELEASES/$to" ] && [ -f "$RELEASES/$to.failed" ]; then
        mv -f "$RELEASES/$to.failed" "$RELEASES/$to"
      fi
      echo "$to" > "$CURRENT"
    fi
    if [ "$from" != unknown ]; then
      mark_failed "$from"
    fi
    echo "ROLLBACK OK: $target ($to) is serving, $active stopped" >&2
    show_version "$target"
    exit 0
  fi
  echo "ROLLBACK FAILED: $target ($to) could not take over (active slot $active untouched)" >&2
  exit 1
}

case "${1:-}" in
  rollback) manual_rollback ;;
  *) deploy_new "${1:-}" ;;
esac
