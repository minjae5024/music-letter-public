#!/usr/bin/env bash
# 서버에서 root 로 실행한다(sudoers 에 이 스크립트만 NOPASSWD 허용: deploy/sudoers-musicletter.example).
# 배포 사용자가 쓸 수 있는 곳은 incoming/ 뿐이고, 이 스크립트와 실행 중인 jar·releases/ 는 root 소유다.
#
# 사용법
#   deploy.sh [커밋]    GitHub Actions 가 incoming/musicletter.jar.new 를 올린 뒤 부른다. 커밋은 판 이름에만 쓴다.
#   deploy.sh rollback  지금 판 바로 전 판으로 되돌린다(헬스는 통과했지만 화면이 깨졌을 때 등). 되돌린 판은 .failed 가 된다.
#
# 배포 순서: 올라온 파일 검사 → 배포 직전 DB 덤프(실패하면 아무것도 바꾸지 않고 멈춤) → releases/ 에 판 저장
#   → 교체·재시작 → /healthz 60초 확인 → 실패하면 전 판으로 되돌리고 같은 확인(ROLLBACK OK / ROLLBACK FAILED).
# 판은 releases/musicletter-<UTC 시각>-<커밋>.jar 로 최근 3개를 남긴다. 실패한 판은 .failed 로 하나만 남긴다
# (남길 3개에 세지 않으므로, 망가진 판을 다시 배포해도 마지막 정상 판이 지워지지 않는다).
# 판을 되돌려도 DB 스키마는 그대로다. 마이그레이션은 하위 호환으로 쓰고, 실패하면 README "DB 변경과 복구"를 따른다.
set -euo pipefail
# 판 이름 비교·정렬을 로캘과 상관없이 바이트 순서로 한다.
export LC_ALL=C

APP_DIR=/opt/musicletter
NEW="$APP_DIR/incoming/musicletter.jar.new"
JAR="$APP_DIR/musicletter.jar"
RELEASES="$APP_DIR/releases"
CURRENT="$RELEASES/CURRENT"
KEEP=3
SERVICE=musicletter
HEALTH_URL=http://127.0.0.1:8083/healthz
INFO_URL=http://127.0.0.1:9083/actuator/info

# 배포 두 개가 겹치지 않게 한다(Actions 와 손으로 하는 rollback).
exec 9>"$APP_DIR/.deploy.lock"
if ! flock -n 9; then
  echo "another deploy is running" >&2
  exit 1
fi

# if·|| 안에서 부르면 bash 가 set -e 를 끄므로, 실패를 반환값으로 직접 올린다.
install_jar() {
  install -m 640 -o root -g musicletter "$1" "$JAR.tmp" || return 1
  mv -f "$JAR.tmp" "$JAR"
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

current_release() {
  if [ -f "$CURRENT" ]; then
    cat "$CURRENT"
  fi
}

# $1 보다 오래된 판 중 가장 새것(없으면 빈 줄).
previous_release() {
  local f prev=""
  while read -r f; do
    if [[ "$f" < "$1" ]]; then
      prev="$f"
    fi
  done < <(releases)
  echo "$prev"
}

# 예전 방식(releases/ 없이 musicletter.jar 하나)으로 돌던 서버면 지금 jar 를 첫 판으로 남긴다.
# releases/ 에 무엇이든 있으면 넘겨받지 않는다(첫 배포가 실패해 남은 jar 를 정상 판으로 삼지 않게).
adopt_legacy() {
  install -d -m 750 -o root -g musicletter "$RELEASES"
  if [ -z "$(current_release)" ] && [ -f "$JAR" ] && [ -z "$(ls -A "$RELEASES")" ]; then
    local name
    name="musicletter-$(date -u -r "$JAR" +%Y%m%dT%H%M%SZ)-legacy.jar"
    install -m 640 -o root -g musicletter "$JAR" "$RELEASES/$name"
    echo "$name" > "$CURRENT"
  fi
}

wait_healthy() {
  local i
  for i in $(seq 1 30); do
    sleep 2
    if curl -fsS --max-time 2 "$HEALTH_URL" >/dev/null; then
      echo "healthy after $((i * 2))s"
      return 0
    fi
  done
  return 1
}

show_version() {
  # 127.0.0.1 관리 포트에서만 열린다. build.commit 이 지금 도는 판이다.
  curl -fsS --max-time 2 "$INFO_URL" || echo "(version unavailable)"
  echo
}

switch_to() {
  if [ ! -f "$RELEASES/$1" ]; then
    echo "release not found: $1" >&2
    return 1
  fi
  install_jar "$RELEASES/$1" || return 1
  echo "$1" > "$CURRENT" || return 1
  systemctl restart "$SERVICE"
}

rollback_to() {
  echo "rolling back to $1" >&2
  if ! switch_to "$1"; then
    echo "ROLLBACK FAILED: could not install $1 (see README 'DB 변경과 복구')" >&2
    return 1
  fi
  if wait_healthy; then
    echo "ROLLBACK OK: $1" >&2
    show_version
    return 0
  fi
  echo "ROLLBACK FAILED: $1 (see README 'DB 변경과 복구', journalctl -u $SERVICE -n 100)" >&2
  return 1
}

# 실패한 판을 releases 목록에서 뺀다(가장 최근 하나만 .failed 로 남긴다).
mark_failed() {
  rm -f "$RELEASES"/*.jar.failed
  mv -f "$RELEASES/$1" "$RELEASES/$1.failed"
}

prune() {
  local cur f
  cur="$(current_release)"
  releases | head -n -"$KEEP" | while read -r f; do
    if [ "$f" != "$cur" ]; then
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

  adopt_legacy
  # 마이그레이션이 데이터를 바꾸다 실패하면 이 덤프로 돌아간다. 덤프가 안 되면 배포하지 않는다.
  if ! "$APP_DIR/backup.sh" pre-deploy; then
    echo "pre-deploy DB dump failed, nothing changed" >&2
    exit 1
  fi

  local prev name
  prev="$(current_release)"
  name="musicletter-$(date -u +%Y%m%dT%H%M%SZ)-$commit.jar"
  install -m 640 -o root -g musicletter "$NEW" "$RELEASES/$name"
  rm -f "$NEW"

  if switch_to "$name" && wait_healthy; then
    echo "DEPLOY OK: $name"
    show_version
    prune
    exit 0
  fi

  echo "health check failed: $name" >&2
  mark_failed "$name"
  if [ -z "$prev" ]; then
    # 첫 배포라 돌아갈 판이 없다. 없는 판을 지금 판으로 남기지 않는다(다음 배포가 고친 jar 로 다시 시작한다).
    rm -f "$CURRENT"
    echo "ROLLBACK FAILED: no previous release" >&2
    exit 1
  fi
  rollback_to "$prev" || true
  exit 1
}

manual_rollback() {
  adopt_legacy
  local cur prev
  cur="$(current_release)"
  if [ -z "$cur" ]; then
    echo "no current release recorded in $CURRENT" >&2
    exit 1
  fi
  prev="$(previous_release "$cur")"
  if [ -z "$prev" ]; then
    echo "no release older than $cur" >&2
    exit 1
  fi
  if rollback_to "$prev"; then
    mark_failed "$cur"
    exit 0
  fi
  exit 1
}

case "${1:-}" in
  rollback) manual_rollback ;;
  *) deploy_new "${1:-}" ;;
esac
