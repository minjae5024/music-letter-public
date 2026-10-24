#!/usr/bin/env bash
# 서버에서 root 로 실행한다(sudoers 에 이 스크립트만 NOPASSWD 허용: deploy/sudoers-musicletter.example).
# 배포 사용자는 docker 그룹에 넣지 않는다(docker 그룹은 root 와 같다). 컨테이너는 이 스크립트만 다룬다.
#
# 사용법
#   deploy.sh <태그>    GitHub Actions 가 부른다. 태그는 커밋 12~40자리(이미지 ghcr.io/minjae5024/music-letter:<태그>).
#                      stdin 으로 "레지스트리 사용자\n토큰\n" 을 받으면 로그인 → pull → 로그아웃한다(그 실행의 GITHUB_TOKEN,
#                      서버에 장기 토큰을 두지 않는다). stdin 이 없으면 서버에 이미 있는 이미지만 쓴다.
#   deploy.sh pull <태그>  이미지만 받아 둔다(슬롯·nginx 는 그대로). stdin 자격 증명은 위와 같다. 첫 전환(cutover) 전에 쓴다.
#   deploy.sh rollback  쉬고 있는 슬롯(바로 전 판)을 띄워 되돌린다(헬스는 통과했지만 화면이 깨졌을 때 등).
#
# 블루그린: 앱 컨테이너 둘(ml-app-blue 172.31.240.21:8083, ml-app-green 172.31.240.22:8084, deploy/docker/compose.yml)
# 중 하나만 살아 있고, ml-nginx 가 /opt/musicletter/nginx-upstream/upstream.conf 한 줄("server <IP>:<포트>;")로 살아 있는
# 쪽에 보낸다. 호스트에서는 두 슬롯이 127.0.0.1:8083/8084 로, nginx 가 127.0.0.1:8080 으로 보인다.
# 배포 순서: 태그 검사 → 이미지 준비(pull) → 살아 있는 슬롯 확인(업스트림 파일; 없으면 첫 배포로 blue) → 배포 직전 DB 덤프
#   (실패하면 아무것도 바꾸지 않고 멈춤) → 쉬는 슬롯에 이미지 기록 → 그 슬롯 컨테이너 재생성 → 127.0.0.1:<포트>/healthz 를
#   60초 확인(실패하면 그 슬롯만 끄고 DEPLOY FAILED, 살아 있는 슬롯은 그대로) → 업스트림 파일을 새 슬롯으로 → nginx -t
#   → nginx -s reload(ml-nginx 안) → 8080 의 /healthz 확인 → 옛 슬롯 정지(앱이 진행 중인 요청을 마무리한다) → DEPLOY OK.
# 옛 슬롯의 컨테이너와 이미지는 그대로 남아 rollback 후보가 된다. 바꾸는 동안 컨테이너 둘이 함께 떠서 메모리는 잠시 2배(1G x 2)다.
# 새 판은 옛 컨테이너가 아직 요청을 받는 동안 Flyway 를 돌리므로 마이그레이션은 하위 호환으로 쓴다(README "DB 변경과 복구").
# 예약 잡은 두 컨테이너가 같이 돌아도 Redis 잡 락(JobLock)으로 하나만 실행된다.
# 판 기록은 releases/HISTORY(배포한 이미지, 오래된 것부터)이고 최근 3개 이미지만 서버에 남긴다(두 슬롯이 쓰는 이미지는 지우지 않는다).
# 실패한 판은 releases/FAILED 에 하나만 적는다.
set -euo pipefail
export LC_ALL=C

# 테스트(deploy/test/deploy-sh-test.sh)가 이 줄만 바꿔 임시 폴더 아래에서 돌린다.
ROOT=
APP_DIR="$ROOT/opt/musicletter"
COMPOSE_FILE="$APP_DIR/docker/compose.yml"
SLOTS="$APP_DIR/slots"
RELEASES="$APP_DIR/releases"
CURRENT="$RELEASES/CURRENT"
HISTORY="$RELEASES/HISTORY"
FAILED="$RELEASES/FAILED"
UPSTREAM="$APP_DIR/nginx-upstream/upstream.conf"
PROXY_HEALTH_URL=http://127.0.0.1:8080/healthz
IMAGE_REPO=ghcr.io/minjae5024/music-letter
REGISTRY=ghcr.io
NGINX=ml-nginx
KEEP=3

# 슬롯 주소는 compose.yml 과 같아야 한다(DockerFilesTest 가 맞춰 본다).
BLUE_IP=172.31.240.21
GREEN_IP=172.31.240.22
BLUE_PORT=8083
GREEN_PORT=8084
BLUE_MANAGEMENT_PORT=9083
GREEN_MANAGEMENT_PORT=9084

# 배포 두 개가 겹치지 않게 한다(Actions 와 손으로 하는 rollback).
exec 9>"$APP_DIR/.deploy.lock"
if ! flock -n 9; then
  echo "another deploy is running" >&2
  exit 1
fi

ip_of() {
  case "$1" in
    blue) echo "$BLUE_IP" ;;
    green) echo "$GREEN_IP" ;;
  esac
}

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

# 업스트림 파일이 가리키는 슬롯. 파일이 없거나 server 줄이 없으면 빈 줄. 모르는 주소면 실패(손으로 고친 파일을 덮어쓰지 않게).
upstream_slot() {
  local addr
  if [ ! -f "$UPSTREAM" ]; then
    return 0
  fi
  addr="$(sed -n 's/^[[:space:]]*server[[:space:]]\{1,\}\([0-9.]\{1,\}:[0-9]\{1,\}\);.*$/\1/p' "$UPSTREAM" | head -n 1)"
  case "$addr" in
    "") ;;
    "$BLUE_IP:$BLUE_PORT") echo blue ;;
    "$GREEN_IP:$GREEN_PORT") echo green ;;
    *)
      echo "$UPSTREAM points at $addr, which is neither blue ($BLUE_IP:$BLUE_PORT) nor green ($GREEN_IP:$GREEN_PORT)" >&2
      return 1
      ;;
  esac
}

# 살아 있는 슬롯: 업스트림 파일이 가리키고 이미지 기록도 있는 슬롯. 그 밖에는 빈 줄(첫 배포).
active_slot() {
  local slot
  slot="$(upstream_slot)" || return 1
  if [ -n "$slot" ] && [ -s "$SLOTS/$slot/IMAGE" ]; then
    echo "$slot"
  fi
}

slot_image() {
  cat "$SLOTS/$1/IMAGE" 2>/dev/null || true
}

slot_release() {
  local image
  image="$(slot_image "$1")"
  echo "${image:-unknown}"
}

# 두 슬롯의 이미지를 함께 넘긴다(compose 가 파일 전체를 해석하므로 다른 슬롯 값도 있어야 경고 없이 돈다).
compose() {
  ML_IMAGE_BLUE="$(slot_image blue)" ML_IMAGE_GREEN="$(slot_image green)" \
    docker compose -f "$COMPOSE_FILE" --profile app "$@"
}

start_slot() {
  compose up -d --no-deps --force-recreate "app-$1"
}

stop_slot() {
  compose stop -t 40 "app-$1"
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
  # 관리 포트는 호스트의 127.0.0.1 에만 게시된다. build.commit 이 그 슬롯에서 도는 판이다.
  curl -fsS --max-time 2 "http://127.0.0.1:$(management_port_of "$1")/actuator/info" || echo "(version unavailable)"
  echo
}

# 쉬는 슬롯 $1 에 이미지 $2 를 기록한다. 그 슬롯에 있던 기록은 .prev 로 두었다가 실패하면 unstage 가 되돌린다
# (실패한 배포가 rollback 후보를 바꾸지 않게).
stage() {
  local dir="$SLOTS/$1"
  install -d -m 750 "$SLOTS" "$dir" || return 1
  rm -f "$dir/IMAGE.prev" "$dir/IMAGE.new"
  echo "$2" > "$dir/IMAGE.new" || return 1
  if [ -f "$dir/IMAGE" ]; then
    mv -f "$dir/IMAGE" "$dir/IMAGE.prev" || return 1
  fi
  mv -f "$dir/IMAGE.new" "$dir/IMAGE" || return 1
}

# stage 가 중간에 실패해도 그 슬롯의 이전 기록(rollback 후보)을 잃지 않는다: .prev 가 있으면 되돌리고, 없으면
# 이번에 쓴 기록($2)일 때만 지운다(옛 기록을 .prev 로 옮기기 전에 실패했으면 IMAGE 는 옛 기록 그대로다).
unstage() {
  local dir="$SLOTS/$1"
  rm -f "$dir/IMAGE.new"
  if [ -f "$dir/IMAGE.prev" ]; then
    mv -f "$dir/IMAGE.prev" "$dir/IMAGE"
  elif [ "$(cat "$dir/IMAGE" 2>/dev/null)" = "$2" ]; then
    rm -f "$dir/IMAGE"
  fi
}

commit_stage() {
  rm -f "$SLOTS/$1/IMAGE.prev"
}

restore_upstream() {
  if [ -f "$UPSTREAM.prev" ]; then
    mv -f "$UPSTREAM.prev" "$UPSTREAM"
  else
    rm -f "$UPSTREAM"
  fi
}

# 업스트림 파일을 슬롯 $1 로 바꾸고 nginx -t 가 통과하면 reload 한다. 검사나 reload 가 실패하면 파일을 되돌린다.
# 파일은 임시 파일 → mv 로 바꾼다. ml-nginx 는 파일이 아니라 폴더를 붙이고 있어 새 파일을 본다.
switch_upstream() {
  local addr
  addr="$(ip_of "$1"):$(port_of "$1")"
  rm -f "$UPSTREAM.prev"
  if [ -f "$UPSTREAM" ]; then
    cp -p "$UPSTREAM" "$UPSTREAM.prev" || return 1
  fi
  printf 'server %s;\n' "$addr" > "$UPSTREAM.tmp" || return 1
  chmod 644 "$UPSTREAM.tmp" || return 1
  mv -f "$UPSTREAM.tmp" "$UPSTREAM" || return 1
  if ! docker exec "$NGINX" nginx -t; then
    echo "nginx -t failed, upstream restored" >&2
    restore_upstream
    return 1
  fi
  if ! docker exec "$NGINX" nginx -s reload; then
    echo "nginx reload failed, upstream restored" >&2
    restore_upstream
    return 1
  fi
  rm -f "$UPSTREAM.prev"
  echo "nginx now sends to $addr ($1)"
}

# 슬롯 $1 을 띄워 헬스를 보고, 통과하면 nginx 를 그쪽으로 돌린 뒤 옛 슬롯 $2(빈 값이면 없음)를 끈다.
# 헬스·nginx 검사가 실패하면 $1 만 끄고 1 을 돌려준다(살아 있는 슬롯은 손대지 않는다).
# 옛 슬롯을 끈 뒤에도 8080 이 답하지 않으면 옛 슬롯을 다시 띄워 되돌린다($3 이 비어 있을 때 한 번만).
activate() {
  local target="$1" old="$2" retry="${3:-}" port
  port="$(port_of "$target")"
  echo "starting ml-app-$target ($(slot_image "$target"), 127.0.0.1:$port)"
  if ! start_slot "$target"; then
    echo "docker compose up app-$target failed" >&2
    stop_slot "$target" || true
    return 1
  fi
  if ! wait_healthy "http://127.0.0.1:$port/healthz" 30; then
    echo "health check failed: ml-app-$target (docker logs --tail 100 ml-app-$target)" >&2
    stop_slot "$target" || true
    return 1
  fi
  if ! switch_upstream "$target"; then
    stop_slot "$target" || true
    return 1
  fi
  # reload 직후, 옛 슬롯이 아직 살아 있을 때 8080 을 본다(여기서 실패하면 되돌려도 서비스가 끊기지 않는다).
  if ! wait_healthy "$PROXY_HEALTH_URL" 5; then
    echo "nginx (8080) unhealthy after switching to $target, switching back" >&2
    if [ -n "$old" ]; then
      switch_upstream "$old" || true
    fi
    stop_slot "$target" || true
    return 1
  fi
  if [ -n "$old" ]; then
    echo "stopping ml-app-$old (in-flight requests finish first)"
    stop_slot "$old" || true
    if ! wait_healthy "$PROXY_HEALTH_URL" 5; then
      echo "nginx (8080) unhealthy after stopping ml-app-$old" >&2
      if [ -z "$retry" ] && activate "$old" "$target" no-retry; then
        echo "ROLLBACK OK: $old is serving again" >&2
      else
        echo "ROLLBACK FAILED: neither slot answers on 8080 (docker ps -a, docker logs ml-nginx)" >&2
      fi
      return 1
    fi
  fi
  # 재시작 정책(unless-stopped) 때문에 재부팅 뒤에는 살아 있던 슬롯만 다시 뜬다(멈춘 슬롯은 멈춘 채 남는다).
}

mark_failed() {
  echo "$1" > "$FAILED"
}

# 최근 KEEP 개 이미지만 남긴다. 두 슬롯이 쓰는 이미지와 CURRENT 는 지우지 않는다.
prune() {
  local keep image
  keep="$(cat "$CURRENT" "$SLOTS"/*/IMAGE 2>/dev/null || true)"
  if [ ! -f "$HISTORY" ]; then
    return 0
  fi
  head -n -"$KEEP" "$HISTORY" | while read -r image; do
    if [ -n "$image" ] && ! printf '%s\n' "$keep" | grep -qxF "$image"; then
      docker image rm "$image" >/dev/null 2>&1 || true
    fi
  done
  tail -n "$KEEP" "$HISTORY" > "$HISTORY.tmp" && mv -f "$HISTORY.tmp" "$HISTORY"
}

# stdin 으로 받은 자격 증명이 있으면 로그인해서 받고 바로 로그아웃한다. 이미 있는 이미지면 받지 않아도 된다.
prepare_image() {
  local image="$1" user="" token=""
  if [ ! -t 0 ]; then
    IFS= read -r user || true
    IFS= read -r token || true
  fi
  if [ -n "$user" ] && [ -n "$token" ]; then
    if ! printf '%s' "$token" | docker login "$REGISTRY" -u "$user" --password-stdin >/dev/null; then
      echo "docker login $REGISTRY failed" >&2
      return 1
    fi
    if ! docker pull -q "$image"; then
      docker logout "$REGISTRY" >/dev/null 2>&1 || true
      echo "docker pull $image failed" >&2
      return 1
    fi
    docker logout "$REGISTRY" >/dev/null 2>&1 || true
  fi
  if ! docker image inspect "$image" >/dev/null 2>&1; then
    echo "image $image is not on this server (pass registry credentials on stdin)" >&2
    return 1
  fi
}

deploy_new() {
  local tag="${1:-}"
  if ! [[ "$tag" =~ ^[0-9a-f]{12,40}$ ]]; then
    echo "usage: deploy.sh <commit 12-40 hex> | rollback" >&2
    exit 1
  fi
  local image="$IMAGE_REPO:$tag"
  if ! prepare_image "$image"; then
    echo "DEPLOY FAILED: image $image unavailable, nothing changed" >&2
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

  install -d -m 750 "$RELEASES"
  if ! stage "$target" "$image"; then
    unstage "$target" "$image"
    mark_failed "$image"
    echo "DEPLOY FAILED: could not record $image for $target (active slot ${active:-none} untouched)" >&2
    exit 1
  fi

  if activate "$target" "$active"; then
    commit_stage "$target"
    echo "$image" > "$CURRENT"
    if ! tail -n 1 "$HISTORY" 2>/dev/null | grep -qxF "$image"; then
      echo "$image" >> "$HISTORY"
    fi
    prune
    echo "DEPLOY OK $tag on $target ($image)"
    show_version "$target"
    exit 0
  fi

  unstage "$target" "$image"
  mark_failed "$image"
  echo "DEPLOY FAILED: $image on $target (active slot ${active:-none} untouched)" >&2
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
  to="$(slot_image "$target")"
  if [ -z "$to" ] || ! docker image inspect "$to" >/dev/null 2>&1; then
    echo "ROLLBACK FAILED: no previous image for $target" >&2
    exit 1
  fi
  from="$(slot_release "$active")"
  echo "rolling back from $active ($from) to $target ($to)" >&2
  if activate "$target" "$active"; then
    echo "$to" > "$CURRENT"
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

pull_only() {
  local tag="${1:-}"
  if ! [[ "$tag" =~ ^[0-9a-f]{12,40}$ ]]; then
    echo "usage: deploy.sh pull <commit 12-40 hex>" >&2
    exit 1
  fi
  if ! prepare_image "$IMAGE_REPO:$tag"; then
    echo "PULL FAILED: $IMAGE_REPO:$tag" >&2
    exit 1
  fi
  echo "PULL OK $IMAGE_REPO:$tag (slots unchanged)"
}

case "${1:-}" in
  rollback) manual_rollback ;;
  pull) pull_only "${2:-}" ;;
  *) deploy_new "${1:-}" ;;
esac
