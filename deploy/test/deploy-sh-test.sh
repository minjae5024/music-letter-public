#!/usr/bin/env bash
# deploy.sh 를 실제 Docker·nginx·curl 없이 임시 폴더에서 돌려 본다(Git Bash·Linux). Gradle 은 이 테스트를 돌리지 않는다.
#   bash deploy/test/deploy-sh-test.sh
# PATH 앞에 가짜 docker·curl·sleep·install·mv(flock 이 없는 Git Bash 에서는 flock 도)을 두고 backup.sh 도 가짜로 둔다.
# install·mv 는 진짜를 부르되, 시험에서 슬롯 기록(slots/)을 쓰다 실패하는 경우를 만들 수 있다.
# 가짜 docker 는
#   - compose up/stop 으로 슬롯이 떠 있는지를 파일(running-<슬롯>)로 적고, up 때 넘어온 ML_IMAGE_BLUE/GREEN 을 compose.log 에 남긴다.
#   - exec ml-nginx nginx -t 는 nginx-t-fail 파일이 있으면 실패하고, -s reload 는 업스트림 파일을 nginx-live 로 복사한다
#     ("지금 보내는 주소"). reload-fail 파일이 있으면 reload 가 실패한다.
#   - login/pull/logout/image inspect/image rm 을 기록하고, 서버에 있는 이미지를 images/<이름> 파일로 둔다.
#     login 은 --password-stdin 으로 받은 값을 login-password 에 남긴다(토큰이 명령줄에 오지 않았는지 따로 본다).
# 가짜 curl 은 8080 을 nginx-live 의 포트로 보내고, 그 포트의 슬롯이 떠 있고 health-<슬롯> 이 ok 일 때만 status ok 를 준다.
# 스크립트는 ROOT= 줄만 임시 폴더로 바꿔 복사한다(운영 경로는 그대로 둔다).
set -euo pipefail
export LC_ALL=C

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
ROOT="$WORK/root"
APP="$ROOT/opt/musicletter"
UPSTREAM="$APP/nginx-upstream/upstream.conf"
COMPOSE="$APP/docker/compose.yml"
export STUB="$WORK/stub"
export FAKE_UPSTREAM="$UPSTREAM"
export FAKE_COMPOSE="$COMPOSE"
REAL_SLEEP="$(command -v sleep)"
REAL_INSTALL="$(command -v install)"
REAL_MV="$(command -v mv)"
export REAL_SLEEP REAL_INSTALL REAL_MV
mkdir -p "$STUB/bin"

BLUE_LINE="server 172.31.240.21:8083;"
GREEN_LINE="server 172.31.240.22:8084;"
REPO=ghcr.io/minjae5024/music-letter
REG_USER=deploy-bot
# 명령줄·출력 어디에도 나오면 안 되는 토큰.
TOKEN=ghs_TOPSECRETtoken0123456789

sed "s#^ROOT=\$#ROOT=$ROOT#" "$HERE/../deploy.sh" > "$WORK/deploy.sh"
if ! grep -q "^ROOT=$ROOT\$" "$WORK/deploy.sh"; then
  echo "deploy.sh 의 ROOT= 줄을 찾지 못했다" >&2
  exit 1
fi
chmod +x "$WORK/deploy.sh"

stub() {
  cat > "$STUB/bin/$1"
  chmod +x "$STUB/bin/$1"
}

stub docker <<'EOF'
#!/usr/bin/env bash
# 가짜 docker: 호출을 기록하고 deploy.sh 가 쓰는 하위 명령만 흉내 낸다. 모르는 모양이면 2 로 끝나 테스트가 드러낸다.
echo "docker $*" >> "$STUB/calls.log"
unexpected() { echo "stub docker: unexpected: $*" >&2; exit 2; }
key() { printf '%s' "$1" | tr '/:' '__'; }
case "${1:-}" in
  login)
    # docker login ghcr.io -u <사용자> --password-stdin (비밀번호는 stdin 으로만)
    if [ $# -ne 5 ] || [ "$2" != ghcr.io ] || [ "$3" != -u ] || [ -z "$4" ] || [ "$5" != --password-stdin ]; then unexpected "$@"; fi
    cat > "$STUB/login-password"
    if [ -e "$STUB/login-fail" ]; then echo "Error response from daemon: denied" >&2; exit 1; fi
    touch "$STUB/logged-in"
    echo "Login Succeeded"
    ;;
  logout)
    [ $# -eq 2 ] && [ "$2" = ghcr.io ] || unexpected "$@"
    rm -f "$STUB/logged-in"
    ;;
  pull)
    [ $# -eq 3 ] && [ "$2" = -q ] || unexpected "$@"
    # 비공개 저장소: 로그인하지 않았으면 받지 못한다.
    if [ -e "$STUB/pull-fail" ] || [ ! -e "$STUB/logged-in" ]; then echo "Error response from daemon: denied" >&2; exit 1; fi
    touch "$STUB/images/$(key "$3")"
    echo "$3"
    ;;
  image)
    [ $# -eq 3 ] || unexpected "$@"
    case "$2" in
      inspect)
        if [ ! -e "$STUB/images/$(key "$3")" ]; then echo "Error: No such image: $3" >&2; exit 1; fi
        echo '[{}]'
        ;;
      rm)
        if [ ! -e "$STUB/images/$(key "$3")" ]; then echo "Error: No such image: $3" >&2; exit 1; fi
        rm -f "$STUB/images/$(key "$3")"
        echo "Untagged: $3"
        ;;
      *) unexpected "$@" ;;
    esac
    ;;
  compose)
    # docker compose -f <compose.yml> --profile app (up -d --no-deps --force-recreate | stop -t 40) app-<슬롯>
    if [ "${2:-}" != -f ] || [ "${3:-}" != "$FAKE_COMPOSE" ] || [ "${4:-}" != --profile ] || [ "${5:-}" != app ]; then unexpected "$@"; fi
    service="${*: -1}"
    slot="${service#app-}"
    case "$slot" in blue|green) ;; *) unexpected "$@" ;; esac
    case "$*" in
      "compose -f $FAKE_COMPOSE --profile app up -d --no-deps --force-recreate app-$slot")
        echo "up app-$slot blue=${ML_IMAGE_BLUE-} green=${ML_IMAGE_GREEN-}" >> "$STUB/compose.log"
        if [ "$slot" = blue ]; then image="${ML_IMAGE_BLUE-}"; else image="${ML_IMAGE_GREEN-}"; fi
        if [ -z "$image" ] || [ ! -e "$STUB/images/$(key "$image")" ]; then echo "stub compose: no image '$image' for app-$slot" >&2; exit 1; fi
        if [ -e "$STUB/up-fail-$slot" ]; then echo "stub compose: up failed" >&2; exit 1; fi
        touch "$STUB/running-$slot"
        ;;
      "compose -f $FAKE_COMPOSE --profile app stop -t 40 app-$slot")
        rm -f "$STUB/running-$slot"
        # on-stop-<슬롯>: 그 슬롯을 끄는 순간 한 번만 실행할 셸 조각(옛 슬롯을 끈 뒤 장애 흉내).
        if [ -f "$STUB/on-stop-$slot" ]; then
          hook="$(cat "$STUB/on-stop-$slot")"
          rm -f "$STUB/on-stop-$slot"
          eval "$hook"
        fi
        ;;
      *) unexpected "$@" ;;
    esac
    ;;
  exec)
    [ "${2:-}" = ml-nginx ] || unexpected "$@"
    case "${*:3}" in
      "nginx -t")
        if [ -e "$STUB/nginx-t-fail" ]; then echo "nginx: [emerg] stub failure" >&2; exit 1; fi
        echo "nginx: configuration file test is successful" >&2
        ;;
      "nginx -s reload")
        if [ -e "$STUB/reload-fail" ]; then echo "nginx: [error] stub reload failure" >&2; exit 1; fi
        cp "$FAKE_UPSTREAM" "$STUB/nginx-live"
        ;;
      *) unexpected "$@" ;;
    esac
    ;;
  *) unexpected "$@" ;;
esac
EOF

stub curl <<'EOF'
#!/usr/bin/env bash
# 가짜 curl: 마지막 인자가 주소. 8080 은 가짜 nginx 가 reload 때 기억한 포트로 보낸다.
# 슬롯이 떠 있고 health-<슬롯> 이 ok 면 status ok. proxy-unreachable-<슬롯> 이 있으면 nginx 가 그 슬롯에 닿지 못한다(502).
url="${*: -1}"
echo "curl $url" >> "$STUB/calls.log"
rest="${url#http://127.0.0.1:}"
port="${rest%%/*}"
path="/${rest#*/}"
via_proxy=""
if [ "$port" = 8080 ]; then
  via_proxy=yes
  port="$(sed -n 's/.*:\([0-9]*\);.*/\1/p' "$STUB/nginx-live" 2>/dev/null)"
  [ -n "$port" ] || exit 7
fi
case "$port" in
  8083|9083) slot=blue ;;
  8084|9084) slot=green ;;
  *) exit 7 ;;
esac
if [ -n "$via_proxy" ] && [ -e "$STUB/proxy-unreachable-$slot" ]; then exit 22; fi
[ -e "$STUB/running-$slot" ] || exit 7
# 동시 배포 시험: hold 파일이 있는 동안 응답을 미룬다.
while [ -e "$STUB/hold" ]; do "$REAL_SLEEP" 0.2; done
case "$path" in
  /healthz)
    if [ "$(cat "$STUB/health-$slot" 2>/dev/null)" = ok ]; then
      printf '{"db":"ok","redis":"ok","status":"ok"}'
      exit 0
    fi
    exit 22
    ;;
  /actuator/info)
    printf '{"build":{"commit":"stub-%s"}}' "$slot"
    exit 0
    ;;
esac
exit 22
EOF

stub sleep <<'EOF'
#!/usr/bin/env bash
# 가짜 sleep: 헬스 대기 60초를 기다리지 않는다.
exit 0
EOF

stub install <<'EOF'
#!/usr/bin/env bash
# 가짜 install: root 가 아니어도 돌게 -o/-g 를 떼고 진짜 install 을 부른다.
# 폴더(-d)는 Git Bash(MSYS)의 install -d -m 이 권한 변경에 실패해 mkdir + chmod 로 만든다.
# install-fail-slots 파일이 있으면 slots/ 아래 폴더 만들기가 실패한다(슬롯 기록 실패 시험).
args=()
mode=""
dir=""
while [ $# -gt 0 ]; do
  case "$1" in
    -o|-g) shift 2 ;;
    -m) mode="$2"; shift 2 ;;
    -d) dir=yes; shift ;;
    *) args+=("$1"); shift ;;
  esac
done
if [ -n "$dir" ] && [ -e "$STUB/install-fail-slots" ] && [[ " ${args[*]}" == */slots/* ]]; then
  echo "install: stub failure" >&2
  exit 1
fi
if [ -n "$dir" ]; then
  mkdir -p "${args[@]}" && chmod "${mode:-755}" "${args[@]}"
  exit $?
fi
if [ -n "$mode" ]; then
  exec "$REAL_INSTALL" -m "$mode" "${args[@]}"
fi
exec "$REAL_INSTALL" "${args[@]}"
EOF

stub mv <<'EOF'
#!/usr/bin/env bash
# 가짜 mv: 진짜 mv 를 부른다. mv-fail 파일에 적힌 꼬리로 끝나는 곳으로 옮길 때 한 번만 실패한다(그 뒤 파일은 지운다).
if [ -f "$STUB/mv-fail" ]; then
  tail_="$(cat "$STUB/mv-fail")"
  dest="${*: -1}"
  if [[ "$dest" == *"$tail_" ]]; then
    rm -f "$STUB/mv-fail"
    echo "mv: stub failure: $dest" >&2
    exit 1
  fi
fi
exec "$REAL_MV" "$@"
EOF

if ! command -v flock >/dev/null 2>&1; then
stub flock <<'EOF'
#!/usr/bin/env bash
# Git Bash 에는 flock 이 없다. 잠금 폴더와 잡은 프로세스(부모 = deploy.sh)의 생존으로 flock -n 을 흉내 낸다.
lock="$STUB/flock.lock"
take() { mkdir "$lock" 2>/dev/null && echo "$PPID" > "$lock/pid"; }
if take; then
  exit 0
fi
if ! kill -0 "$(cat "$lock/pid" 2>/dev/null)" 2>/dev/null; then
  rm -rf "$lock"
  take && exit 0
fi
exit 1
EOF
fi

export PATH="$STUB/bin:$PATH"

img() { echo "$REPO:$1"; }
image_file() { echo "$STUB/images/$(printf '%s' "$(img "$1")" | tr '/:' '__')"; }
# 서버에 그 태그의 이미지가 이미 있는 것으로 둔다.
have_image() {
  local t
  for t in "$@"; do touch "$(image_file "$t")"; done
}
has_image() { test -e "$(image_file "$1")"; }

# 서버 폴더를 처음 상태로 만든다(Ansible 이 스택을 놓은 뒤, 첫 배포 전). 가짜 명령의 상태 파일도 모두 지운다.
fresh_root() {
  rm -rf "$ROOT"
  find "$STUB" -mindepth 1 -maxdepth 1 ! -name bin -exec rm -rf {} +
  mkdir -p "$APP/nginx-upstream" "$APP/docker" "$STUB/images"
  echo "# stub compose file" > "$COMPOSE"
  cat > "$APP/backup.sh" <<'EOF'
#!/usr/bin/env bash
echo "backup.sh $*" >> "$STUB/calls.log"
[ ! -e "$STUB/backup-fail" ]
EOF
  chmod +x "$APP/backup.sh"
  echo ok > "$STUB/health-blue"
  echo ok > "$STUB/health-green"
}

# deploy.sh 를 돌린다. stdin 은 비어 있다(/dev/null). 출력은 $WORK/out, 종료 코드는 RC.
# 모든 호출은 $WORK/all-calls.log 에도 모아 마지막에 토큰이 한 번도 명령줄에 오지 않았는지 본다.
run() {
  run_in /dev/null "$@"
}
# run_in <stdin 파일> <인자...>
run_in() {
  local input="$1"
  shift
  : > "$STUB/calls.log"
  : > "$STUB/compose.log"
  RC=0
  "$WORK/deploy.sh" "$@" < "$input" > "$WORK/out" 2>&1 || RC=$?
  cat "$STUB/calls.log" >> "$WORK/all-calls.log"
  cat "$WORK/out" >> "$WORK/all-out.log"
}
# 레지스트리 자격 증명("사용자\n토큰\n")을 stdin 으로 넘겨 돌린다.
run_creds() {
  printf '%s\n%s\n' "$REG_USER" "$TOKEN" > "$WORK/creds"
  run_in "$WORK/creds" "$@"
}

# 서버 상태(앱 폴더의 파일과 내용, 떠 있는 슬롯, nginx 가 보내는 곳, 있는 이미지)를 한 덩어리 글로.
snapshot() {
  local f
  (cd "$APP" && find . -type f ! -name .deploy.lock | sort) | while read -r f; do
    echo "== $f"
    cat "$APP/$f"
  done
  echo "== running"
  ls "$STUB" | grep '^running-' || true
  echo "== nginx-live"
  cat "$STUB/nginx-live" 2>/dev/null || true
  echo "== images"
  ls "$STUB/images"
}

pass=0
fail=0
ok() { pass=$((pass + 1)); }
bad() { fail=$((fail + 1)); echo "FAIL: $*" >&2; }
# expect <설명> <명령...>: 명령이 성공해야 한다.
expect() {
  local what="$1"
  shift
  if "$@"; then ok; else bad "$what"; fi
}
expect_eq() {
  if [ "$2" = "$3" ]; then ok; else bad "$1: '$2' (기대: '$3')"; fi
}
expect_out() { expect "출력에 '$1' 이 없다: $(cat "$WORK/out")" grep -q -- "$1" "$WORK/out"; }
expect_not_out() {
  if grep -q -- "$1" "$WORK/out"; then bad "출력에 '$1' 이 있다: $(cat "$WORK/out")"; else ok; fi
}
expect_called() { expect "$1 이 불리지 않았다" grep -qF -- "$1" "$STUB/calls.log"; }
expect_not_called() {
  if grep -qF -- "$1" "$STUB/calls.log"; then bad "$1 이 불렸다"; else ok; fi
}
# calls.log 에서 $1 이 $2 보다 먼저 나와야 한다(각각 처음 나온 줄).
expect_before() {
  local a b
  a="$(grep -n -m1 -F -- "$1" "$STUB/calls.log" | cut -d: -f1 || true)"
  b="$(grep -n -m1 -F -- "$2" "$STUB/calls.log" | cut -d: -f1 || true)"
  if [ -n "$a" ] && [ -n "$b" ] && [ "$a" -lt "$b" ]; then ok; else bad "'$1'(${a:-없음}) 이 '$2'(${b:-없음}) 보다 먼저여야 한다"; fi
}
expect_unchanged() {
  local now
  now="$(snapshot)"
  if [ "$now" = "$1" ]; then ok; else bad "서버 상태가 바뀌었다: $(diff <(echo "$1") <(echo "$now") || true)"; fi
}
slot_img() { cat "$APP/slots/$1/IMAGE" 2>/dev/null || echo "(없음)"; }
no_prev() { test -z "$(find "$APP/slots" -name 'IMAGE.prev' -o -name 'IMAGE.new' 2>/dev/null)"; }
no_upstream_temp() { test ! -e "$UPSTREAM.prev" && test ! -e "$UPSTREAM.tmp"; }
lines() { printf '%s\n' "$@"; }
UP="docker compose -f $COMPOSE --profile app up -d --no-deps --force-recreate"
STOP="docker compose -f $COMPOSE --profile app stop -t 40"
NGINX_T="docker exec ml-nginx nginx -t"
RELOAD="docker exec ml-nginx nginx -s reload"
LOGIN="docker login ghcr.io -u $REG_USER --password-stdin"

T_A=aaaaaaaaaaaa
T_B=bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb
T_C=cccccccccccc
T_D=dddddddddddd
T_E=eeeeeeeeeeee
T_F=0123456789ab
T_G=fedcba987654

echo "# 1. 첫 배포: 업스트림 파일이 없으면 blue 로 가고 끌 옛 슬롯은 없다(서버에 있는 이미지, 자격 증명 없음)"
fresh_root
have_image "$T_A"
run "$T_A"
expect_eq "종료 코드" "$RC" 0
expect_out "^DEPLOY OK $T_A on blue ($(img "$T_A"))"
expect_out '"commit":"stub-blue"'
expect_eq "업스트림" "$(cat "$UPSTREAM")" "$BLUE_LINE"
expect_eq "nginx 가 보내는 곳" "$(cat "$STUB/nginx-live")" "$BLUE_LINE"
expect_eq "blue 슬롯 이미지" "$(slot_img blue)" "$(img "$T_A")"
expect "green 슬롯은 비어 있다" test ! -e "$APP/slots/green/IMAGE"
expect_eq "CURRENT" "$(cat "$APP/releases/CURRENT")" "$(img "$T_A")"
expect_eq "HISTORY" "$(cat "$APP/releases/HISTORY")" "$(img "$T_A")"
expect "FAILED 는 없다" test ! -e "$APP/releases/FAILED"
expect_called "docker image inspect $(img "$T_A")"
expect_not_called "docker login"
expect_not_called "docker pull"
expect_not_called "docker logout"
expect_before "docker image inspect" "backup.sh pre-deploy"
expect_before "backup.sh pre-deploy" "$UP app-blue"
expect_eq "compose 에 넘긴 이미지" "$(cat "$STUB/compose.log")" "up app-blue blue=$(img "$T_A") green="
expect_before "$UP app-blue" "curl http://127.0.0.1:8083/healthz"
expect_before "curl http://127.0.0.1:8083/healthz" "$NGINX_T"
expect_before "$NGINX_T" "$RELOAD"
expect_before "$RELOAD" "curl http://127.0.0.1:8080/healthz"
expect_before "curl http://127.0.0.1:8080/healthz" "curl http://127.0.0.1:9083/actuator/info"
expect_not_called "stop -t 40"
expect_not_called "docker image rm"
expect "blue 가 떠 있다" test -e "$STUB/running-blue"
expect "green 은 안 떠 있다" test ! -e "$STUB/running-green"
expect "업스트림 임시 파일이 남지 않는다" no_upstream_temp
expect "슬롯에 .prev 가 남지 않는다" no_prev

echo "# 2. 되돌릴 판이 없으면 rollback 을 거절하고 아무것도 바꾸지 않는다"
before="$(snapshot)"
run rollback
expect_eq "종료 코드" "$RC" 1
expect_out "ROLLBACK FAILED: no previous image for green"
expect_not_called "docker compose"
expect_not_called "docker exec"
expect_unchanged "$before"

echo "# 3. 두 번째 배포(자격 증명을 stdin 으로): login → pull → logout 뒤 green 으로 가고, reload 와 8080 확인 뒤에 blue 를 끈다"
run_creds "$T_B"
expect_eq "종료 코드" "$RC" 0
expect_out "^DEPLOY OK $T_B on green ($(img "$T_B"))"
expect_out '"commit":"stub-green"'
expect_called "$LOGIN"
expect_called "docker pull -q $(img "$T_B")"
expect_called "docker logout ghcr.io"
expect_before "$LOGIN" "docker pull -q"
expect_before "docker pull -q" "docker logout ghcr.io"
expect_before "docker logout ghcr.io" "docker image inspect $(img "$T_B")"
expect_before "docker image inspect" "backup.sh pre-deploy"
expect_eq "토큰은 stdin 으로 docker login 에 간다" "$(cat "$STUB/login-password")" "$TOKEN"
expect "로그아웃되어 있다" test ! -e "$STUB/logged-in"
expect "토큰이 명령줄에 없다" test -z "$(grep -F -- "$TOKEN" "$STUB/calls.log" || true)"
expect "토큰이 출력에 없다" test -z "$(grep -F -- "$TOKEN" "$WORK/out" || true)"
expect "받은 이미지가 있다" has_image "$T_B"
expect_eq "업스트림" "$(cat "$UPSTREAM")" "$GREEN_LINE"
expect_eq "nginx 가 보내는 곳" "$(cat "$STUB/nginx-live")" "$GREEN_LINE"
expect_eq "green 슬롯 이미지" "$(slot_img green)" "$(img "$T_B")"
expect_eq "blue 슬롯 이미지는 전 판(rollback 후보)" "$(slot_img blue)" "$(img "$T_A")"
expect_eq "compose 에 두 슬롯 이미지를 함께 넘긴다" "$(cat "$STUB/compose.log")" "up app-green blue=$(img "$T_A") green=$(img "$T_B")"
expect_before "curl http://127.0.0.1:8084/healthz" "$NGINX_T"
expect_before "$RELOAD" "$STOP app-blue"
expect_before "curl http://127.0.0.1:8080/healthz" "$STOP app-blue"
expect_not_called "$STOP app-green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
expect "green 이 떠 있다" test -e "$STUB/running-green"
expect_eq "CURRENT" "$(cat "$APP/releases/CURRENT")" "$(img "$T_B")"
expect_eq "HISTORY" "$(cat "$APP/releases/HISTORY")" "$(lines "$(img "$T_A")" "$(img "$T_B")")"
expect "슬롯에 .prev 가 남지 않는다" no_prev
expect "업스트림 임시 파일이 남지 않는다" no_upstream_temp

echo "# 4. 헬스 실패: 새 슬롯만 끄고 살아 있는 슬롯과 업스트림은 그대로, 슬롯의 전 판도 그대로"
echo down > "$STUB/health-blue"
have_image "$T_C"
run "$T_C"
expect_eq "종료 코드" "$RC" 1
expect_out "health check failed: ml-app-blue"
expect_out "DEPLOY FAILED: $(img "$T_C") on blue (active slot green untouched)"
expect_not_called "docker exec"
expect_not_called "$STOP app-green"
expect_called "$STOP app-blue"
expect_eq "업스트림 그대로" "$(cat "$UPSTREAM")" "$GREEN_LINE"
expect_eq "blue 슬롯은 전 판으로 돌아간다" "$(slot_img blue)" "$(img "$T_A")"
expect "슬롯에 .prev 가 남지 않는다" no_prev
expect_eq "FAILED" "$(cat "$APP/releases/FAILED")" "$(img "$T_C")"
expect_eq "CURRENT 그대로" "$(cat "$APP/releases/CURRENT")" "$(img "$T_B")"
expect_eq "HISTORY 그대로" "$(cat "$APP/releases/HISTORY")" "$(lines "$(img "$T_A")" "$(img "$T_B")")"
expect "green 이 떠 있다" test -e "$STUB/running-green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
echo ok > "$STUB/health-blue"

echo "# 5. nginx -t 실패: reload 하지 않고 업스트림 파일을 되돌리며 새 슬롯을 끈다. FAILED 는 마지막 하나만"
touch "$STUB/nginx-t-fail"
have_image "$T_D"
run "$T_D"
expect_eq "종료 코드" "$RC" 1
expect_out "nginx -t failed, upstream restored"
expect_out "DEPLOY FAILED: $(img "$T_D") on blue (active slot green untouched)"
expect_called "$NGINX_T"
expect_not_called "$RELOAD"
expect_eq "업스트림 그대로" "$(cat "$UPSTREAM")" "$GREEN_LINE"
expect_eq "nginx 가 보내는 곳 그대로" "$(cat "$STUB/nginx-live")" "$GREEN_LINE"
expect "업스트림 임시 파일이 남지 않는다" no_upstream_temp
expect_not_called "$STOP app-green"
expect_called "$STOP app-blue"
expect_eq "blue 슬롯은 전 판으로 돌아간다" "$(slot_img blue)" "$(img "$T_A")"
expect_eq "FAILED 는 이번 판 하나만" "$(cat "$APP/releases/FAILED")" "$(img "$T_D")"
expect "green 이 떠 있다" test -e "$STUB/running-green"
rm -f "$STUB/nginx-t-fail"

echo "# 5b. nginx reload 실패: 업스트림 파일을 되돌리고 새 슬롯을 끈다"
touch "$STUB/reload-fail"
run "$T_D"
expect_eq "종료 코드" "$RC" 1
expect_out "nginx reload failed, upstream restored"
expect_out "DEPLOY FAILED: $(img "$T_D") on blue"
expect_eq "업스트림 그대로" "$(cat "$UPSTREAM")" "$GREEN_LINE"
expect "업스트림 임시 파일이 남지 않는다" no_upstream_temp
expect_not_called "$STOP app-green"
expect_eq "blue 슬롯은 전 판으로 돌아간다" "$(slot_img blue)" "$(img "$T_A")"
expect "green 이 떠 있다" test -e "$STUB/running-green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
rm -f "$STUB/reload-fail"

echo "# 5c. 전환 직후 8080 실패(옛 슬롯은 아직 떠 있음): 업스트림을 옛 슬롯으로 되돌리고 새 슬롯만 끈다"
touch "$STUB/proxy-unreachable-blue"
have_image "$T_E"
run "$T_E"
expect_eq "종료 코드" "$RC" 1
expect_out "nginx (8080) unhealthy after switching to blue, switching back"
expect_out "DEPLOY FAILED: $(img "$T_E") on blue (active slot green untouched)"
expect_eq "업스트림은 green 으로 돌아온다" "$(cat "$UPSTREAM")" "$GREEN_LINE"
expect_eq "nginx 도 green 으로 돌아온다" "$(cat "$STUB/nginx-live")" "$GREEN_LINE"
expect_eq "reload 두 번(전환, 되돌림)" "$(grep -cF -- "$RELOAD" "$STUB/calls.log")" 2
expect_called "$STOP app-blue"
expect_not_called "$STOP app-green"
expect "green 이 떠 있다" test -e "$STUB/running-green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
expect_eq "blue 슬롯은 전 판으로 돌아간다" "$(slot_img blue)" "$(img "$T_A")"
expect_eq "FAILED" "$(cat "$APP/releases/FAILED")" "$(img "$T_E")"
expect_eq "CURRENT 그대로" "$(cat "$APP/releases/CURRENT")" "$(img "$T_B")"
expect "업스트림 임시 파일이 남지 않는다" no_upstream_temp
rm -f "$STUB/proxy-unreachable-blue"

echo "# 5d. 컨테이너 생성 실패(compose up): 헬스도 보지 않고 그 슬롯만 끈다"
touch "$STUB/up-fail-blue"
run "$T_E"
expect_eq "종료 코드" "$RC" 1
expect_out "docker compose up app-blue failed"
expect_out "DEPLOY FAILED: $(img "$T_E") on blue"
expect_not_called "curl http://127.0.0.1:8083/healthz"
expect_not_called "docker exec"
expect_eq "업스트림 그대로" "$(cat "$UPSTREAM")" "$GREEN_LINE"
expect_eq "blue 슬롯은 전 판으로 돌아간다" "$(slot_img blue)" "$(img "$T_A")"
expect "green 이 떠 있다" test -e "$STUB/running-green"
rm -f "$STUB/up-fail-blue"

echo "# 6. rollback: 쉬는 슬롯(blue, 전 판)을 띄워 헬스를 본 뒤 업스트림을 돌리고 green 을 끈다"
run rollback
expect_eq "종료 코드" "$RC" 0
expect_out "^ROLLBACK OK: blue ($(img "$T_A")) is serving, green stopped"
expect_out '"commit":"stub-blue"'
expect_eq "업스트림" "$(cat "$UPSTREAM")" "$BLUE_LINE"
expect_eq "compose 에 넘긴 이미지" "$(cat "$STUB/compose.log")" "up app-blue blue=$(img "$T_A") green=$(img "$T_B")"
expect_before "curl http://127.0.0.1:8083/healthz" "$NGINX_T"
expect_before "$NGINX_T" "$RELOAD"
expect_before "$RELOAD" "$STOP app-green"
expect_not_called "docker login"
expect_not_called "docker pull"
expect_not_called "backup.sh"
expect "blue 가 떠 있다" test -e "$STUB/running-blue"
expect "green 은 꺼졌다" test ! -e "$STUB/running-green"
expect_eq "CURRENT 는 되돌린 판" "$(cat "$APP/releases/CURRENT")" "$(img "$T_A")"
expect_eq "되돌린 판은 FAILED" "$(cat "$APP/releases/FAILED")" "$(img "$T_B")"
expect_eq "green 슬롯 이미지는 그대로(다시 앞으로 갈 수 있다)" "$(slot_img green)" "$(img "$T_B")"
expect_eq "HISTORY 는 rollback 으로 바뀌지 않는다" "$(cat "$APP/releases/HISTORY")" "$(lines "$(img "$T_A")" "$(img "$T_B")")"

echo "# 6b. 다시 rollback 하면 앞으로(green) 돌아간다"
run rollback
expect_eq "종료 코드" "$RC" 0
expect_out "^ROLLBACK OK: green ($(img "$T_B"))"
expect_eq "업스트림" "$(cat "$UPSTREAM")" "$GREEN_LINE"
expect "green 이 떠 있다" test -e "$STUB/running-green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
expect_eq "CURRENT" "$(cat "$APP/releases/CURRENT")" "$(img "$T_B")"
expect_eq "FAILED" "$(cat "$APP/releases/FAILED")" "$(img "$T_A")"

echo "# 6c. 쉬는 슬롯의 이미지가 서버에서 지워졌으면 rollback 을 거절한다"
rm -f "$(image_file "$T_A")"
before="$(snapshot)"
run rollback
expect_eq "종료 코드" "$RC" 1
expect_out "ROLLBACK FAILED: no previous image for blue"
expect_called "docker image inspect $(img "$T_A")"
expect_not_called "docker compose"
expect_unchanged "$before"
have_image "$T_A"

echo "# 7. 옛 슬롯을 끈 뒤 8080 실패: 옛 슬롯을 다시 띄워 자동으로 되돌린다(ROLLBACK OK), 배포는 실패"
# green(옛 슬롯)을 끄는 순간 새 blue 도 죽는다.
echo 'rm -f "$STUB/running-blue"' > "$STUB/on-stop-green"
have_image "$T_F"
run "$T_F"
expect_eq "종료 코드" "$RC" 1
expect_out "nginx (8080) unhealthy after stopping ml-app-green"
expect_out "ROLLBACK OK: green is serving again"
expect_out "DEPLOY FAILED: $(img "$T_F") on blue (active slot green untouched)"
expect_before "$STOP app-green" "$UP app-green"
expect_eq "업스트림은 green" "$(cat "$UPSTREAM")" "$GREEN_LINE"
expect_eq "nginx 도 green" "$(cat "$STUB/nginx-live")" "$GREEN_LINE"
expect "green 이 떠 있다" test -e "$STUB/running-green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
expect_eq "blue 슬롯은 전 판으로 돌아간다" "$(slot_img blue)" "$(img "$T_A")"
expect_eq "green 슬롯 이미지 그대로" "$(slot_img green)" "$(img "$T_B")"
expect_eq "green 은 제 이미지로 다시 뜬다" "$(tail -n 1 "$STUB/compose.log")" "up app-green blue=$(img "$T_F") green=$(img "$T_B")"
expect_eq "FAILED" "$(cat "$APP/releases/FAILED")" "$(img "$T_F")"
expect_eq "CURRENT 그대로" "$(cat "$APP/releases/CURRENT")" "$(img "$T_B")"
expect_eq "HISTORY 그대로" "$(cat "$APP/releases/HISTORY")" "$(lines "$(img "$T_A")" "$(img "$T_B")")"
expect "슬롯에 .prev 가 남지 않는다" no_prev
expect "업스트림 임시 파일이 남지 않는다" no_upstream_temp

echo "# 7b. 수동 rollback 중 옛 슬롯을 끈 뒤 8080 실패: green 으로 되돌아오고 rollback 은 실패로 끝난다"
echo 'rm -f "$STUB/running-blue"' > "$STUB/on-stop-green"
run rollback
expect_eq "종료 코드" "$RC" 1
expect_out "ROLLBACK OK: green is serving again"
expect_out "ROLLBACK FAILED: blue ($(img "$T_A")) could not take over (active slot green untouched)"
expect_eq "업스트림은 green" "$(cat "$UPSTREAM")" "$GREEN_LINE"
expect "green 이 떠 있다" test -e "$STUB/running-green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
expect_eq "CURRENT 그대로" "$(cat "$APP/releases/CURRENT")" "$(img "$T_B")"
expect_eq "FAILED 그대로" "$(cat "$APP/releases/FAILED")" "$(img "$T_F")"

echo "# 7c. 옛 슬롯을 끈 뒤 둘 다 답하지 않으면 ROLLBACK FAILED 를 알린다"
# green 을 끄는 순간 새 blue 가 죽고, green 도 다시 떠서는 헬스를 통과하지 못한다.
echo 'rm -f "$STUB/running-blue"; echo down > "$STUB/health-green"' > "$STUB/on-stop-green"
have_image "$T_G"
run "$T_G"
expect_eq "종료 코드" "$RC" 1
expect_out "nginx (8080) unhealthy after stopping ml-app-green"
expect_out "health check failed: ml-app-green"
expect_out "ROLLBACK FAILED: neither slot answers on 8080"
expect_out "DEPLOY FAILED: $(img "$T_G") on blue"
expect_not_out "ROLLBACK OK"
expect "green 은 꺼졌다" test ! -e "$STUB/running-green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
expect_eq "자동 되돌림은 한 번만(green 은 한 번만 다시 띄운다)" "$(grep -cF -- "$UP app-green" "$STUB/calls.log")" 1
expect_eq "blue 슬롯은 전 판으로 돌아간다" "$(slot_img blue)" "$(img "$T_A")"
expect_eq "FAILED" "$(cat "$APP/releases/FAILED")" "$(img "$T_G")"
expect_eq "CURRENT 그대로" "$(cat "$APP/releases/CURRENT")" "$(img "$T_B")"
echo ok > "$STUB/health-green"
# 손으로 복구: 업스트림은 blue 를 가리킨 채 남았으므로 rollback 이 green 을 다시 띄운다.
run rollback
expect_eq "복구 rollback 종료 코드" "$RC" 0
expect_out "^ROLLBACK OK: green ($(img "$T_B"))"
expect_eq "업스트림은 green" "$(cat "$UPSTREAM")" "$GREEN_LINE"
expect "green 이 떠 있다" test -e "$STUB/running-green"

echo "# 8. 세 번 더 배포(green→blue, blue→green, green→blue)하면 HISTORY 와 이미지는 최근 3개만 남고 슬롯 이미지는 지우지 않는다"
fresh_root
have_image 111111111111 222222222222 333333333333 444444444444 555555555555
run 111111111111
expect_eq "1 배포" "$RC" 0
run 222222222222
expect_eq "2 배포" "$RC" 0
expect_not_called "docker image rm"
run 333333333333
expect_eq "3 배포(green→blue) 종료 코드" "$RC" 0
expect_out "^DEPLOY OK 333333333333 on blue"
expect_eq "3 배포 업스트림" "$(cat "$UPSTREAM")" "$BLUE_LINE"
expect_before "$RELOAD" "$STOP app-green"
expect "3 배포 뒤 green 은 꺼졌다" test ! -e "$STUB/running-green"
expect_not_called "docker image rm"
run 444444444444
expect_eq "4 배포" "$RC" 0
expect_called "docker image rm $(img 111111111111)"
expect_eq "4 배포 뒤 HISTORY" "$(cat "$APP/releases/HISTORY")" "$(lines "$(img 222222222222)" "$(img 333333333333)" "$(img 444444444444)")"
run 555555555555
expect_eq "5 배포" "$RC" 0
expect_called "docker image rm $(img 222222222222)"
expect_eq "HISTORY 는 최근 3개" "$(cat "$APP/releases/HISTORY")" "$(lines "$(img 333333333333)" "$(img 444444444444)" "$(img 555555555555)")"
expect "가장 오래된 이미지는 지워진다" test ! -e "$(image_file 111111111111)"
expect "두 번째 이미지도 지워진다" test ! -e "$(image_file 222222222222)"
expect "남길 이미지(3)" has_image 333333333333
expect "남길 이미지(4, green 슬롯)" has_image 444444444444
expect "남길 이미지(5, blue 슬롯)" has_image 555555555555
expect_eq "blue 슬롯" "$(slot_img blue)" "$(img 555555555555)"
expect_eq "green 슬롯" "$(slot_img green)" "$(img 444444444444)"
expect_eq "업스트림" "$(cat "$UPSTREAM")" "$BLUE_LINE"

echo "# 8b. HISTORY 앞쪽에 있어도 슬롯이 쓰는 이미지(rollback 후보)는 지우지 않는다"
# 손으로 고친 HISTORY: blue 슬롯 이미지(5, 지금 살아 있음)가 맨 앞, 그 뒤로 지난 이미지들. 다음 배포는 green 으로 간다.
have_image 999999999991 999999999992 999999999993 666666666666
lines "$(img 555555555555)" "$(img 999999999991)" "$(img 999999999992)" "$(img 999999999993)" > "$APP/releases/HISTORY"
run 666666666666
expect_eq "종료 코드" "$RC" 0
expect_out "^DEPLOY OK 666666666666 on green"
expect_not_called "docker image rm $(img 555555555555)"
expect_called "docker image rm $(img 999999999991)"
expect_not_called "docker image rm $(img 999999999992)"
expect_not_called "docker image rm $(img 999999999993)"
expect_not_called "docker image rm $(img 666666666666)"
expect "rollback 후보(blue 슬롯 5)는 남는다" has_image 555555555555
expect "새 이미지는 남는다" has_image 666666666666
expect "HISTORY 에서 밀려난 지난 이미지는 지워진다" test ! -e "$(image_file 999999999991)"
expect_eq "HISTORY 는 최근 3개" "$(cat "$APP/releases/HISTORY")" "$(lines "$(img 999999999992)" "$(img 999999999993)" "$(img 666666666666)")"

echo "# 8c. 같은 이미지를 다시 배포하면 HISTORY 에 겹쳐 적지 않는다"
run 666666666666
expect_eq "종료 코드" "$RC" 0
expect_out "^DEPLOY OK 666666666666 on blue"
expect_eq "HISTORY 그대로" "$(cat "$APP/releases/HISTORY")" "$(lines "$(img 999999999992)" "$(img 999999999993)" "$(img 666666666666)")"
expect_not_called "docker image rm"
expect "rollback 후보 이미지는 남는다" has_image 666666666666

echo "# 9. 동시 실행: 잠금을 잡은 배포가 끝날 때까지 두 번째는 거절된다(두 번째는 아무것도 바꾸지 않는다)"
have_image 777777777777 888888888888
touch "$STUB/hold"
: > "$STUB/calls.log"
"$WORK/deploy.sh" 777777777777 < /dev/null > "$WORK/out-bg" 2>&1 &
bg=$!
for i in $(seq 1 100); do
  if grep -q "curl" "$STUB/calls.log" 2>/dev/null; then break; fi
  "$REAL_SLEEP" 0.2
done
lines_before="$(wc -l < "$STUB/calls.log")"
RC2=0
"$WORK/deploy.sh" 888888888888 < /dev/null > "$WORK/out2" 2>&1 || RC2=$?
expect_eq "두 번째 배포 종료 코드" "$RC2" 1
expect "두 번째는 잠금에 막힌다" grep -q "another deploy is running" "$WORK/out2"
expect_eq "두 번째는 아무것도 부르지 않는다" "$(wc -l < "$STUB/calls.log")" "$lines_before"
RC2=0
"$WORK/deploy.sh" rollback < /dev/null > "$WORK/out2" 2>&1 || RC2=$?
expect_eq "배포 중 rollback 종료 코드" "$RC2" 1
expect "배포 중 rollback 도 잠금에 막힌다" grep -q "another deploy is running" "$WORK/out2"
RC2=0
"$WORK/deploy.sh" pull 888888888888 < /dev/null > "$WORK/out2" 2>&1 || RC2=$?
expect_eq "배포 중 pull 종료 코드" "$RC2" 1
expect "배포 중 pull 도 잠금에 막힌다" grep -q "another deploy is running" "$WORK/out2"
rm -f "$STUB/hold"
RC=0
wait "$bg" || RC=$?
cat "$STUB/calls.log" >> "$WORK/all-calls.log"
expect_eq "첫 배포 종료 코드" "$RC" 0
expect "첫 배포는 끝까지 간다" grep -q "^DEPLOY OK 777777777777 on green" "$WORK/out-bg"

echo "# 10. 배포 직전 덤프 실패: 아무것도 바꾸지 않는다"
touch "$STUB/backup-fail"
before="$(snapshot)"
run 888888888888
expect_eq "종료 코드" "$RC" 1
expect_out "pre-deploy DB dump failed, nothing changed"
expect_called "backup.sh pre-deploy"
expect_not_called "docker compose"
expect_not_called "docker exec"
expect_unchanged "$before"
rm -f "$STUB/backup-fail"

echo "# 11. 태그가 커밋(12~40자리 소문자 16진)이 아니면 이미지·덤프 전에 거부한다"
printf '%s\n%s\n' "$REG_USER" "$TOKEN" > "$WORK/creds"
before="$(snapshot)"
for t in "" abc 12345678901 "$(printf 'a%.0s' $(seq 1 41))" ABCDEF012345 "abcdef01234g" "abcdef012345:latest" "../abcdef012345" "-abcdef012345" "abcdef012345 x"; do
  run_in "$WORK/creds" "$t"
  expect_eq "'$t' 종료 코드" "$RC" 1
  expect_out "^usage: deploy.sh"
  expect_not_called "docker"
  expect_not_called "backup.sh"
done
expect_unchanged "$before"
expect "로그인하지 않았다" test ! -e "$STUB/login-password"

echo "# 12. 자격 증명 없이(stdin 비어 있음) 서버에 없는 이미지: 로그인·pull 없이 DEPLOY FAILED, 아무것도 바꾸지 않는다"
before="$(snapshot)"
run abcdef012345
expect_eq "종료 코드" "$RC" 1
expect_out "image $(img abcdef012345) is not on this server"
expect_out "DEPLOY FAILED: image $(img abcdef012345) unavailable, nothing changed"
expect_called "docker image inspect $(img abcdef012345)"
expect_not_called "docker login"
expect_not_called "docker pull"
expect_not_called "docker logout"
expect_not_called "backup.sh"
expect_not_called "docker compose"
expect_unchanged "$before"

echo "# 12b. 토큰 없이 사용자 줄만 오면 로그인하지 않는다"
printf '%s\n' "$REG_USER" > "$WORK/user-only"
run_in "$WORK/user-only" abcdef012345
expect_eq "종료 코드" "$RC" 1
expect_not_called "docker login"
expect_not_called "docker pull"
expect_out "DEPLOY FAILED: image $(img abcdef012345) unavailable, nothing changed"
expect_unchanged "$before"

echo "# 13. pull 실패: 그래도 로그아웃하고, DEPLOY FAILED 이며 아무것도 바꾸지 않는다"
touch "$STUB/pull-fail"
run_creds abcdef012345
expect_eq "종료 코드" "$RC" 1
expect_out "docker pull $(img abcdef012345) failed"
expect_out "DEPLOY FAILED: image $(img abcdef012345) unavailable, nothing changed"
expect_before "$LOGIN" "docker pull -q $(img abcdef012345)"
expect_before "docker pull -q" "docker logout ghcr.io"
expect "로그아웃되어 있다" test ! -e "$STUB/logged-in"
expect_not_called "backup.sh"
expect_not_called "docker compose"
expect_unchanged "$before"
rm -f "$STUB/pull-fail"

echo "# 13b. login 실패: pull 하지 않고 DEPLOY FAILED, 아무것도 바꾸지 않는다"
touch "$STUB/login-fail"
run_creds abcdef012345
expect_eq "종료 코드" "$RC" 1
expect_out "docker login ghcr.io failed"
expect_out "DEPLOY FAILED: image $(img abcdef012345) unavailable, nothing changed"
expect_called "$LOGIN"
expect_not_called "docker pull"
expect_not_called "backup.sh"
expect "로그인 상태가 아니다" test ! -e "$STUB/logged-in"
expect_unchanged "$before"
rm -f "$STUB/login-fail"

echo "# 14. pull 모드: 자격 증명으로 login → pull → logout 하고 이미지만 받는다(슬롯·업스트림·판 기록은 그대로)"
before="$(snapshot)"
run_creds pull abcdef012345
expect_eq "종료 코드" "$RC" 0
expect_out "^PULL OK $(img abcdef012345) (slots unchanged)"
expect_before "$LOGIN" "docker pull -q $(img abcdef012345)"
expect_before "docker pull -q" "docker logout ghcr.io"
expect_before "docker logout ghcr.io" "docker image inspect $(img abcdef012345)"
expect_eq "토큰은 stdin 으로 docker login 에 간다" "$(cat "$STUB/login-password")" "$TOKEN"
expect "로그아웃되어 있다" test ! -e "$STUB/logged-in"
expect "받은 이미지가 있다" has_image abcdef012345
expect_not_called "backup.sh"
expect_not_called "docker compose"
expect_not_called "docker exec"
expect_not_called "curl"
expect_not_called "docker image rm"
expect_eq "이미지 하나만 늘고 나머지 상태는 그대로" "$(snapshot | grep -vF "$(basename "$(image_file abcdef012345)")")" "$before"

echo "# 14b. pull 모드: 이미 있는 이미지는 자격 증명 없이도 PULL OK"
run pull abcdef012345
expect_eq "종료 코드" "$RC" 0
expect_out "^PULL OK $(img abcdef012345)"
expect_not_called "docker login"
expect_not_called "docker pull"

echo "# 14c. pull 모드: 자격 증명 없이 서버에 없는 이미지면 PULL FAILED, 아무것도 바꾸지 않는다"
before="$(snapshot)"
run pull 0000000000ff
expect_eq "종료 코드" "$RC" 1
expect_out "PULL FAILED: $(img 0000000000ff)"
expect_not_out "PULL OK"
expect_not_called "docker login"
expect_not_called "backup.sh"
expect_not_called "docker compose"
expect_unchanged "$before"

echo "# 14d. pull 모드: pull 이 실패해도 로그아웃하고 PULL FAILED"
touch "$STUB/pull-fail"
run_creds pull 0000000000ff
expect_eq "종료 코드" "$RC" 1
expect_out "PULL FAILED: $(img 0000000000ff)"
expect_before "docker pull -q" "docker logout ghcr.io"
expect "로그아웃되어 있다" test ! -e "$STUB/logged-in"
expect_unchanged "$before"
rm -f "$STUB/pull-fail"

echo "# 14e. pull 모드: 태그가 틀리면 docker 를 부르지 않는다"
for t in "" abc ABCDEF012345 "abcdef012345:latest" rollback; do
  run_creds pull "$t"
  expect_eq "pull '$t' 종료 코드" "$RC" 1
  expect_out "^usage: deploy.sh pull"
  expect_not_called "docker"
done
expect_unchanged "$before"

echo "# 15. 서버 준비대로 업스트림 파일(blue 주소)만 있고 슬롯이 비어 있으면 첫 배포는 blue"
fresh_root
printf '%s\n' "$BLUE_LINE" > "$UPSTREAM"
cp "$UPSTREAM" "$STUB/nginx-live"
have_image 0a0a0a0a0a0a
run 0a0a0a0a0a0a
expect_eq "종료 코드" "$RC" 0
expect_out "no active slot, first deploy goes to blue"
expect_out "^DEPLOY OK 0a0a0a0a0a0a on blue"
expect_not_called "stop -t 40"
expect_eq "업스트림" "$(cat "$UPSTREAM")" "$BLUE_LINE"

echo "# 16. 아무 슬롯도 없으면 rollback 을 거절한다"
fresh_root
printf '%s\n' "$BLUE_LINE" > "$UPSTREAM"
before="$(snapshot)"
run rollback
expect_eq "종료 코드" "$RC" 1
expect_out "ROLLBACK FAILED: no active slot"
expect_not_called "docker"
expect_unchanged "$before"

echo "# 17. 업스트림이 모르는 주소(예: systemd 시절 127.0.0.1:8083)를 가리키면 덤프 전에 멈추고 파일을 덮지 않는다"
for line in "server 127.0.0.1:8083;" "server 172.31.240.21:8084;" "server 172.31.240.99:8083;"; do
  fresh_root
  printf '%s\n' "$line" > "$UPSTREAM"
  have_image 0b0b0b0b0b0b
  before="$(snapshot)"
  run 0b0b0b0b0b0b
  expect_eq "'$line' 배포 종료 코드" "$RC" 1
  expect_out "neither blue (172.31.240.21:8083) nor green (172.31.240.22:8084)"
  expect_not_out "DEPLOY OK"
  expect_not_called "backup.sh"
  expect_not_called "docker compose"
  expect_not_called "docker exec"
  expect_unchanged "$before"
  run rollback
  expect_eq "'$line' rollback 종료 코드" "$RC" 1
  expect_out "neither blue"
  expect_not_called "docker compose"
  expect_unchanged "$before"
done

echo "# 18. 쉬는 슬롯에 이미지를 기록하다 실패해도 그 슬롯의 전 판(rollback 후보)은 남는다"
# stage_fail_case <설명> <실패 준비 명령>: blue=A(rollback 후보), green=B(살아 있음)에서 C 배포의 기록 단계를 실패시킨다.
stage_fail_case() {
  local what="$1" setup="$2"
  echo "#   $what"
  fresh_root
  have_image "$T_A" "$T_B" "$T_C"
  run "$T_A"
  run "$T_B"
  expect_eq "$what: 준비(green 이 살아 있다)" "$(cat "$UPSTREAM")" "$GREEN_LINE"
  eval "$setup"
  run "$T_C"
  rm -f "$STUB/install-fail-slots" "$STUB/mv-fail"
  expect_eq "$what: 종료 코드" "$RC" 1
  expect_out "DEPLOY FAILED: could not record $(img "$T_C") for blue (active slot green untouched)"
  expect_eq "$what: blue 슬롯 이미지는 전 판 그대로" "$(slot_img blue)" "$(img "$T_A")"
  expect_eq "$what: green 슬롯 이미지 그대로" "$(slot_img green)" "$(img "$T_B")"
  expect "$what: 슬롯에 .prev·.new 가 남지 않는다" no_prev
  expect_not_called "docker compose"
  expect_not_called "docker exec"
  expect_eq "$what: 업스트림 그대로" "$(cat "$UPSTREAM")" "$GREEN_LINE"
  expect_eq "$what: CURRENT 그대로" "$(cat "$APP/releases/CURRENT")" "$(img "$T_B")"
  expect_eq "$what: FAILED" "$(cat "$APP/releases/FAILED")" "$(img "$T_C")"
  expect "$what: green 이 떠 있다" test -e "$STUB/running-green"
  run rollback
  expect_eq "$what: 뒤이은 rollback 종료 코드" "$RC" 0
  expect_out "^ROLLBACK OK: blue ($(img "$T_A"))"
  expect_eq "$what: rollback 뒤 업스트림" "$(cat "$UPSTREAM")" "$BLUE_LINE"
}
stage_fail_case "슬롯 폴더 만들기(install -d) 실패" 'touch "$STUB/install-fail-slots"'
stage_fail_case "전 판을 .prev 로 옮기기 실패" 'echo /slots/blue/IMAGE.prev > "$STUB/mv-fail"'
stage_fail_case "전 판을 옮긴 뒤 새 기록을 IMAGE 로 옮기기 실패" 'echo /slots/blue/IMAGE > "$STUB/mv-fail"'

echo "#   첫 배포에서 기록 실패: 슬롯에 아무것도 남지 않고 다음 배포는 다시 첫 배포다"
for setup in 'touch "$STUB/install-fail-slots"' 'echo /slots/blue/IMAGE > "$STUB/mv-fail"'; do
  fresh_root
  have_image "$T_A"
  eval "$setup"
  run "$T_A"
  rm -f "$STUB/install-fail-slots" "$STUB/mv-fail"
  expect_eq "첫 배포 기록 실패 종료 코드" "$RC" 1
  expect_out "DEPLOY FAILED: could not record $(img "$T_A") for blue (active slot none untouched)"
  expect "blue 슬롯 기록이 없다" test ! -e "$APP/slots/blue/IMAGE"
  expect "슬롯에 .prev·.new 가 남지 않는다" no_prev
  expect_not_called "docker compose"
  expect "업스트림 파일은 만들지 않는다" test ! -e "$UPSTREAM"
  run "$T_A"
  expect_eq "다시 배포 종료 코드" "$RC" 0
  expect_out "^DEPLOY OK $T_A on blue"
done

echo "# 19. 처음부터 끝까지 토큰은 어떤 명령줄에도, 어떤 출력에도 나오지 않는다"
expect "자격 증명을 넘긴 실행이 있었다" grep -qF -- "$LOGIN" "$WORK/all-calls.log"
expect "토큰이 명령줄에 없다(전체)" test -z "$(grep -F -- "$TOKEN" "$WORK/all-calls.log" || true)"
expect "토큰이 출력에 없다(전체)" test -z "$(grep -F -- "$TOKEN" "$WORK/all-out.log" || true)"

echo "passed $pass, failed $fail"
[ "$fail" -eq 0 ]
