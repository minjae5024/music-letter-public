#!/usr/bin/env bash
# deploy.sh 를 실제 systemd·nginx·curl 없이 임시 폴더에서 돌려 본다(Git Bash·Linux). Gradle 은 이 테스트를 돌리지 않는다.
#   bash deploy/test/deploy-sh-test.sh
# PATH 앞에 가짜 systemctl·nginx·curl·sleep·install(flock 이 없는 Git Bash 에서는 flock 도)을 두고 backup.sh 도 가짜로 둔다.
# 가짜 systemctl 은 슬롯이 떠 있는지를 파일(running-<슬롯>)로 적고, 가짜 nginx 는 reload 때 업스트림 파일을 읽어
# "지금 보내는 포트"를 기억한다. 가짜 curl 은 그 포트의 슬롯이 떠 있고 health-<슬롯> 이 ok 일 때만 status ok 를 준다.
# 스크립트는 ROOT= 줄만 임시 폴더로 바꿔 복사한다(운영 경로는 그대로 둔다).
set -euo pipefail
export LC_ALL=C

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
ROOT="$WORK/root"
APP="$ROOT/opt/musicletter"
UPSTREAM="$ROOT/etc/nginx/musicletter-upstream.conf"
export STUB="$WORK/stub"
export FAKE_UPSTREAM="$UPSTREAM"
REAL_SLEEP="$(command -v sleep)"
REAL_INSTALL="$(command -v install)"
export REAL_SLEEP REAL_INSTALL
mkdir -p "$STUB/bin"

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

stub systemctl <<'EOF'
#!/usr/bin/env bash
# 가짜 systemctl: 호출을 기록하고, 슬롯이 떠 있는지를 running-<슬롯> 파일로 둔다.
echo "systemctl $*" >> "$STUB/calls.log"
verb=""
unit=""
for a in "$@"; do
  case "$a" in
    --*) ;;
    *) if [ -z "$verb" ]; then verb="$a"; else unit="$a"; fi ;;
  esac
done
slot="${unit#musicletter@}"
case "$verb" in
  restart|start) touch "$STUB/running-$slot" ;;
  stop) rm -f "$STUB/running-$slot" ;;
  enable|disable) ;;
  *) echo "stub systemctl: unexpected: $*" >&2; exit 2 ;;
esac
EOF

stub nginx <<'EOF'
#!/usr/bin/env bash
# 가짜 nginx: -t 는 nginx-t-fail 파일이 있으면 실패, -s reload 는 업스트림 파일을 읽어 지금 보내는 포트로 기억한다.
echo "nginx $*" >> "$STUB/calls.log"
case "$*" in
  "-t")
    if [ -e "$STUB/nginx-t-fail" ]; then
      echo "nginx: [emerg] stub failure" >&2
      exit 1
    fi
    echo "nginx: configuration file test is successful" >&2
    ;;
  "-s reload") cp "$FAKE_UPSTREAM" "$STUB/nginx-live" ;;
  *) echo "stub nginx: unexpected: $*" >&2; exit 2 ;;
esac
EOF

stub curl <<'EOF'
#!/usr/bin/env bash
# 가짜 curl: 마지막 인자가 주소. 8080 은 가짜 nginx 가 기억한 포트로 보낸다. 슬롯이 떠 있고 health-<슬롯> 이 ok 면 status ok.
url="${*: -1}"
echo "curl $url" >> "$STUB/calls.log"
rest="${url#http://127.0.0.1:}"
port="${rest%%/*}"
path="/${rest#*/}"
if [ "$port" = 8080 ]; then
  port="$(sed -n 's/.*:\([0-9]*\);.*/\1/p' "$STUB/nginx-live" 2>/dev/null)"
  [ -n "$port" ] || exit 7
fi
case "$port" in
  8083|9083) slot=blue ;;
  8084|9084) slot=green ;;
  *) exit 7 ;;
esac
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
    printf '{"build":{"commit":"stub"}}'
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
if [ -n "$dir" ]; then
  mkdir -p "${args[@]}" && chmod "${mode:-755}" "${args[@]}"
  exit $?
fi
if [ -n "$mode" ]; then
  exec "$REAL_INSTALL" -m "$mode" "${args[@]}"
fi
exec "$REAL_INSTALL" "${args[@]}"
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

# 서버 폴더를 처음 상태로 만든다(README "서버 준비" 뒤, 첫 배포 전).
fresh_root() {
  rm -rf "$ROOT" "$STUB"/running-* "$STUB"/health-* "$STUB/nginx-live" "$STUB/nginx-t-fail" "$STUB/hold" \
    "$STUB/backup-fail" "$STUB/flock.lock"
  mkdir -p "$APP/incoming" "$ROOT/etc/nginx" "$ROOT/etc/musicletter"
  cp "$HERE/../slots/blue.env" "$HERE/../slots/green.env" "$ROOT/etc/musicletter/"
  cat > "$APP/backup.sh" <<'EOF'
#!/usr/bin/env bash
echo "backup.sh $*" >> "$STUB/calls.log"
[ ! -e "$STUB/backup-fail" ]
EOF
  chmod +x "$APP/backup.sh"
  echo ok > "$STUB/health-blue"
  echo ok > "$STUB/health-green"
}

# PK 머리글 뒤에 커밋을 적어 어느 판인지 알 수 있는, 1MB 넘는 가짜 jar.
make_jar() {
  { printf 'PK%s' "$1"; head -c 1100000 /dev/zero; } > "$APP/incoming/musicletter.jar.new"
}

jar_commit() {
  head -c 9 "$1" | tail -c 7
}

# deploy.sh 를 돌린다. 출력은 $WORK/out, 종료 코드는 RC.
run() {
  : > "$STUB/calls.log"
  RC=0
  "$WORK/deploy.sh" "$@" > "$WORK/out" 2>&1 || RC=$?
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
expect_called() { expect "$1 이 불리지 않았다" grep -qF -- "$1" "$STUB/calls.log"; }
expect_not_called() {
  if grep -qF -- "$1" "$STUB/calls.log"; then bad "$1 이 불렸다"; else ok; fi
}
# calls.log 에서 $1 이 $2 보다 먼저 나와야 한다.
expect_before() {
  local a b
  a="$(grep -n -m1 -F -- "$1" "$STUB/calls.log" | cut -d: -f1 || true)"
  b="$(grep -n -m1 -F -- "$2" "$STUB/calls.log" | cut -d: -f1 || true)"
  if [ -n "$a" ] && [ -n "$b" ] && [ "$a" -lt "$b" ]; then ok; else bad "'$1'(${a:-없음}) 이 '$2'(${b:-없음}) 보다 먼저여야 한다"; fi
}
release_count() { ls "$APP/releases" | grep -c '\.jar$' || true; }
has_release() { ls "$APP/releases"/*-"$1".jar >/dev/null 2>&1; }
has_failed_release() { ls "$APP/releases"/*-"$1".jar.failed >/dev/null 2>&1; }
expect_no_release() {
  if has_release "$2"; then bad "$1"; else ok; fi
}

echo "# 1. 첫 배포: 업스트림 파일이 없으면 blue 로 가고 끌 옛 슬롯은 없다"
fresh_root
make_jar aaaaaaa
run aaaaaaa
expect_eq "종료 코드" "$RC" 0
expect_out "^DEPLOY OK aaaaaaa on blue"
expect_eq "업스트림" "$(cat "$UPSTREAM")" "server 127.0.0.1:8083;"
expect_eq "blue 슬롯 jar" "$(jar_commit "$APP/slots/blue/musicletter.jar")" aaaaaaa
expect_eq "blue COMMIT" "$(cat "$APP/slots/blue/COMMIT")" aaaaaaa
expect_before "backup.sh pre-deploy" "systemctl restart musicletter@blue"
expect_before "curl http://127.0.0.1:8083/healthz" "nginx -t"
expect_before "nginx -t" "nginx -s reload"
expect_before "nginx -s reload" "curl http://127.0.0.1:8080/healthz"
expect_not_called "systemctl stop"
expect_called "systemctl --quiet enable musicletter@blue"
expect "incoming 이 비워진다" test ! -e "$APP/incoming/musicletter.jar.new"
expect_eq "releases 수" "$(release_count)" 1
expect_eq "CURRENT" "$(cat "$APP/releases/CURRENT")" "$(cat "$APP/slots/blue/RELEASE")"
expect "blue 가 떠 있다" test -e "$STUB/running-blue"
expect "green 은 안 떠 있다" test ! -e "$STUB/running-green"
expect "업스트림 임시 파일이 남지 않는다" test ! -e "$UPSTREAM.prev"

echo "# 2. 되돌릴 판이 없으면 rollback 을 거절하고 아무것도 바꾸지 않는다"
run rollback
expect_eq "종료 코드" "$RC" 1
expect_out "ROLLBACK FAILED: no previous jar"
expect_not_called "systemctl"
expect_not_called "nginx"
expect_eq "업스트림 그대로" "$(cat "$UPSTREAM")" "server 127.0.0.1:8083;"

echo "# 3. 두 번째 배포: green 으로 가고, reload 와 8080 확인 뒤에 blue 를 끈다"
make_jar bbbbbbb
run bbbbbbb
expect_eq "종료 코드" "$RC" 0
expect_out "^DEPLOY OK bbbbbbb on green"
expect_eq "업스트림" "$(cat "$UPSTREAM")" "server 127.0.0.1:8084;"
expect_eq "green 슬롯 jar" "$(jar_commit "$APP/slots/green/musicletter.jar")" bbbbbbb
expect_eq "blue 슬롯 jar 는 전 판(rollback 후보)" "$(jar_commit "$APP/slots/blue/musicletter.jar")" aaaaaaa
expect_before "curl http://127.0.0.1:8084/healthz" "nginx -t"
expect_before "nginx -s reload" "systemctl stop musicletter@blue"
expect_before "curl http://127.0.0.1:8080/healthz" "systemctl stop musicletter@blue"
expect_called "systemctl --quiet disable musicletter@blue"
expect_called "systemctl --quiet enable musicletter@green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
expect "green 이 떠 있다" test -e "$STUB/running-green"
expect_eq "releases 수" "$(release_count)" 2
expect_eq "CURRENT" "$(cat "$APP/releases/CURRENT")" "$(cat "$APP/slots/green/RELEASE")"
expect "슬롯에 .prev 가 남지 않는다" test -z "$(ls "$APP/slots/green" "$APP/slots/blue" | grep prev || true)"

echo "# 4. 헬스 실패: 새 슬롯만 끄고 살아 있는 슬롯과 업스트림은 그대로, 슬롯의 전 판도 그대로"
echo down > "$STUB/health-blue"
make_jar ccccccc
run ccccccc
expect_eq "종료 코드" "$RC" 1
expect_out "DEPLOY FAILED: .* on blue (active slot green untouched)"
expect_not_called "nginx"
expect_not_called "systemctl stop musicletter@green"
expect_called "systemctl stop musicletter@blue"
expect_eq "업스트림 그대로" "$(cat "$UPSTREAM")" "server 127.0.0.1:8084;"
expect_eq "blue 슬롯은 전 판으로 돌아간다" "$(jar_commit "$APP/slots/blue/musicletter.jar")" aaaaaaa
expect_eq "blue COMMIT 도" "$(cat "$APP/slots/blue/COMMIT")" aaaaaaa
expect "실패한 판은 .failed" has_failed_release ccccccc
expect_eq "releases 수(.failed 제외)" "$(release_count)" 2
expect "green 이 떠 있다" test -e "$STUB/running-green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
echo ok > "$STUB/health-blue"

echo "# 5. nginx -t 실패: reload 하지 않고 업스트림 파일을 되돌리며 새 슬롯을 끈다"
touch "$STUB/nginx-t-fail"
make_jar ddddddd
run ddddddd
expect_eq "종료 코드" "$RC" 1
expect_out "DEPLOY FAILED"
expect_called "nginx -t"
expect_not_called "nginx -s reload"
expect_eq "업스트림 그대로" "$(cat "$UPSTREAM")" "server 127.0.0.1:8084;"
expect "업스트림 임시 파일이 남지 않는다" test ! -e "$UPSTREAM.prev"
expect_not_called "systemctl stop musicletter@green"
expect_called "systemctl stop musicletter@blue"
expect_eq "blue 슬롯은 전 판으로 돌아간다" "$(jar_commit "$APP/slots/blue/musicletter.jar")" aaaaaaa
expect "실패한 판은 .failed 하나만" has_failed_release ddddddd
expect "앞서 실패한 판의 .failed 는 지워진다" test ! -e "$(ls "$APP/releases"/*-ccccccc.jar.failed 2>/dev/null || echo "$WORK/none")"
rm -f "$STUB/nginx-t-fail"

echo "# 6. rollback: 쉬는 슬롯(blue, 전 판)을 띄워 헬스를 본 뒤 업스트림을 돌리고 green 을 끈다"
run rollback
expect_eq "종료 코드" "$RC" 0
expect_out "^ROLLBACK OK: blue"
expect_eq "업스트림" "$(cat "$UPSTREAM")" "server 127.0.0.1:8083;"
expect_before "curl http://127.0.0.1:8083/healthz" "nginx -t"
expect_before "nginx -t" "nginx -s reload"
expect_before "nginx -s reload" "systemctl stop musicletter@green"
expect "blue 가 떠 있다" test -e "$STUB/running-blue"
expect "green 은 꺼졌다" test ! -e "$STUB/running-green"
expect_eq "CURRENT 는 되돌린 판" "$(cat "$APP/releases/CURRENT")" "$(cat "$APP/slots/blue/RELEASE")"
expect "되돌린 판은 .failed" has_failed_release bbbbbbb
expect_eq "green 슬롯 jar 는 그대로(다시 앞으로 갈 수 있다)" "$(jar_commit "$APP/slots/green/musicletter.jar")" bbbbbbb

echo "# 6b. 다시 rollback 하면 앞으로(green) 돌아가고 그 판은 .failed 에서 정상 목록으로 돌아온다"
run rollback
expect_eq "종료 코드" "$RC" 0
expect_out "^ROLLBACK OK: green"
expect_eq "업스트림" "$(cat "$UPSTREAM")" "server 127.0.0.1:8084;"
expect "green 이 떠 있다" test -e "$STUB/running-green"
expect "blue 는 꺼졌다" test ! -e "$STUB/running-blue"
expect "bbbbbbb 판이 정상 목록에 돌아온다" has_release bbbbbbb
expect "aaaaaaa 판은 .failed" has_failed_release aaaaaaa
expect_eq "CURRENT" "$(cat "$APP/releases/CURRENT")" "$(cat "$APP/slots/green/RELEASE")"
expect "CURRENT 가 가리키는 판이 있다" test -e "$APP/releases/$(cat "$APP/releases/CURRENT")"

echo "# 7. 세 번 더 배포하면 releases 는 최근 3개만 남고 두 슬롯의 판은 지우지 않는다"
for c in eeeeeee fffffff 1111111; do
  make_jar "$c"
  run "$c"
  expect_eq "$c 배포 종료 코드" "$RC" 0
done
expect_eq "releases 수" "$(release_count)" 3
expect_no_release "가장 오래된 판(bbbbbbb)은 지워진다" bbbbbbb
expect "두 슬롯의 판은 남는다" has_release fffffff
expect "두 슬롯의 판은 남는다(2)" has_release 1111111
expect_eq "blue 슬롯 jar" "$(jar_commit "$APP/slots/blue/musicletter.jar")" 1111111
expect_eq "green 슬롯 jar" "$(jar_commit "$APP/slots/green/musicletter.jar")" fffffff
expect_eq "업스트림" "$(cat "$UPSTREAM")" "server 127.0.0.1:8083;"

echo "# 8. 동시 실행: 잠금을 잡은 배포가 끝날 때까지 두 번째는 거절된다"
make_jar 2222222
touch "$STUB/hold"
: > "$STUB/calls.log"
"$WORK/deploy.sh" 2222222 > "$WORK/out-bg" 2>&1 &
bg=$!
for i in $(seq 1 100); do
  if grep -q "curl" "$STUB/calls.log" 2>/dev/null; then break; fi
  "$REAL_SLEEP" 0.2
done
RC2=0
"$WORK/deploy.sh" 3333333 > "$WORK/out2" 2>&1 || RC2=$?
expect_eq "두 번째 배포 종료 코드" "$RC2" 1
expect "두 번째는 잠금에 막힌다" grep -q "another deploy is running" "$WORK/out2"
rm -f "$STUB/hold"
RC=0
wait "$bg" || RC=$?
expect_eq "첫 배포 종료 코드" "$RC" 0
expect "첫 배포는 끝까지 간다" grep -q "^DEPLOY OK 2222222 on green" "$WORK/out-bg"

echo "# 9. 배포 직전 덤프 실패: 아무것도 바꾸지 않는다"
touch "$STUB/backup-fail"
make_jar 4444444
run 4444444
expect_eq "종료 코드" "$RC" 1
expect_out "pre-deploy DB dump failed"
expect_not_called "systemctl"
expect_not_called "nginx"
expect "incoming 은 그대로" test -e "$APP/incoming/musicletter.jar.new"
rm -f "$STUB/backup-fail" "$APP/incoming/musicletter.jar.new"

echo "# 10. jar 가 아니면 덤프 전에 거부한다"
printf 'not a jar' > "$APP/incoming/musicletter.jar.new"
run 5555555
expect_eq "종료 코드" "$RC" 1
expect_out "does not look like a jar"
expect_not_called "backup.sh"
rm -f "$APP/incoming/musicletter.jar.new"

echo "# 11. 서버 준비대로 업스트림 파일(8083)만 있고 슬롯이 비어 있으면 첫 배포는 blue"
fresh_root
printf 'server 127.0.0.1:8083;\n' > "$UPSTREAM"
cp "$UPSTREAM" "$STUB/nginx-live"
make_jar 6666666
run 6666666
expect_eq "종료 코드" "$RC" 0
expect_out "^DEPLOY OK 6666666 on blue"
expect_not_called "systemctl stop"

echo "# 12. 업스트림이 모르는 포트를 가리키면 덤프 전에 멈춘다"
printf 'server 127.0.0.1:9999;\n' > "$UPSTREAM"
make_jar 7777777
run 7777777
expect_eq "종료 코드" "$RC" 1
expect_out "neither blue"
expect_not_called "backup.sh"

echo "passed $pass, failed $fail"
[ "$fail" -eq 0 ]
