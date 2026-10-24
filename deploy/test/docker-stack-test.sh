#!/bin/bash
# 운영 컨테이너 스택(deploy/docker/compose.yml)을 Linux Docker 에서 실제로 띄워 본다.
#   bash deploy/test/docker-stack-test.sh          # 저장소 루트에서. 버리는 DinD 컨테이너를 띄워 그 안에서 아래를 돈다
#
# 보는 것(앱 수준 판단은 DockerFrontIntegrationTest 가, 여기서는 Docker 가 실제로 그렇게 동작하는지를 본다):
#   - 이미지가 뜨고 MySQL 8.4·Redis 7.4(ACL)·nginx 를 거쳐 /healthz 가 db·redis ok
#   - 호스트에서 127.0.0.1:8080 으로 들어온 요청의 출발지가 컨테이너 안에서 게이트웨이(172.31.240.1)라
#     관리용 SSH 터널(CF 헤더 없음)은 관리 화면을 열고, cloudflared 요청(CF 헤더)은 404
#   - cloudflared 가 붙인 이용자 IP 가 접속 로그의 IP 해시가 된다(이용자들이 게이트웨이 하나로 합쳐지지 않음)
#   - 게시 포트가 모두 127.0.0.1(Docker 는 UFW 를 우회한다), Redis default 사용자 꺼짐, 로그 파일이 호스트 musicletter 소유
# 필요한 것: Docker, build/libs/musicletter.jar(./gradlew bootJar). 처음에는 이미지 내려받기로 몇 분 걸린다.
set -euo pipefail

if [ "${ML_STACK_TEST_DISPOSABLE:-}" != 1 ]; then
  root=$(cd "$(dirname "$0")/../.." && pwd)
  [ -f "$root/build/libs/musicletter.jar" ] || { echo "build/libs/musicletter.jar 가 없다(./gradlew bootJar)" >&2; exit 2; }
  # Windows Git Bash 에서는 docker 에 Windows 경로를 넘긴다.
  mount=$( (cd "$root" && pwd -W 2>/dev/null) || echo "$root")
  name="ml-stack-test-$$"
  trap 'docker rm -f "$name" >/dev/null 2>&1 || true' EXIT
  MSYS_NO_PATHCONV=1 docker run -d --privileged --name "$name" -v "$mount:/src:ro" \
    -e ML_STACK_TEST_DISPOSABLE=1 docker:27-dind >/dev/null
  for _ in $(seq 1 60); do docker exec "$name" docker info >/dev/null 2>&1 && break; sleep 1; done
  docker exec "$name" apk add --no-cache bash curl >/dev/null
  MSYS_NO_PATHCONV=1 docker exec -e ML_STACK_TEST_DISPOSABLE=1 -e SRC=/src "$name" bash /src/deploy/test/docker-stack-test.sh
  exit $?
fi

# ── 여기부터는 버리는 Docker 호스트(DinD) 안. /etc·/opt·/var 를 Ansible 처럼 채운다. ──
SRC=${SRC:-/src}
IMAGE=music-letter:stacktest
pass=0
fail=0
ok() { pass=$((pass + 1)); echo "ok - $1"; }
no() { fail=$((fail + 1)); echo "not ok - $1"; }
expect() { local d=$1; shift; if "$@"; then ok "$d"; else no "$d"; fi; }
rand() { head -c 32 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c "${1:-32}"; }
dump_logs() { docker logs --tail 80 ml-app-blue 2>&1 | sed 's/^/    /' || true; }

echo "# 이미지"
docker build -q -t "$IMAGE" -f "$SRC/Dockerfile" "$SRC" >/dev/null

echo "# 호스트 준비(Ansible 흉내)"
addgroup -S -g 984 musicletter && adduser -S -u 997 -G musicletter -H musicletter
install -d -m 750 -o 997 -g 984 /var/log/musicletter /var/lib/musicletter
install -m 640 -o 997 -g 984 "$SRC/deploy/banned-words.example.txt" /var/lib/musicletter/banned-words.txt
install -d /opt/musicletter/docker/nginx /opt/musicletter/docker/redis /opt/musicletter/nginx-upstream /etc/musicletter
cp "$SRC/deploy/docker/compose.yml" /opt/musicletter/docker/
cp "$SRC/deploy/docker/nginx/musicletter.conf" /opt/musicletter/docker/nginx/
printf 'ML_UID=997\nML_GID=984\n' > /opt/musicletter/docker/.env
ROOT_PW=$(rand) DB_PW=$(rand) REDIS_PW=$(rand) OPS_PW=$(rand)
printf 'MYSQL_ROOT_PASSWORD=%s\n' "$ROOT_PW" > /etc/musicletter/mysql.env
printf 'REDISCLI_AUTH=%s\n' "$OPS_PW" > /etc/musicletter/redis.env
sed -e "s/<앱 비밀번호>/$REDIS_PW/" -e "s/<운영 비밀번호>/$OPS_PW/" "$SRC/deploy/docker/redis/redis.conf.example" \
  > /opt/musicletter/docker/redis/redis.conf
chown 999:1000 /opt/musicletter/docker/redis/redis.conf && chmod 600 /opt/musicletter/docker/redis/redis.conf && chmod 700 /opt/musicletter/docker/redis
cat > /etc/musicletter.env <<EOF
ML_BASE_URL=https://ml.example.test
ML_CONTACT_EMAIL=contact@example.test
ML_OPERATOR_NAME=스택 시험 운영자
ML_DB_URL=jdbc:mysql://127.0.0.1:3306/musicletter
ML_DB_USER=musicletter
ML_DB_PASSWORD=$DB_PW
ML_REDIS_HOST=127.0.0.1
ML_REDIS_PORT=6379
ML_REDIS_DB=2
ML_REDIS_USER=musicletter
ML_REDIS_PASSWORD=$REDIS_PW
ML_YT_API_KEY=stack-test-not-a-key
ML_OAUTH_GOOGLE_ID=stack-test-id
ML_OAUTH_GOOGLE_SECRET=stack-test-secret
ML_MAIL_MODE=log
ML_CRYPTO_KEY=$(rand 48)
ML_HASH_PEPPER=$(rand 48)
ML_SENDER_COOKIE_KEY=$(rand 48)
ML_ADMIN_CIDRS=100.64.0.0/10,fd7a:115c:a1e0::/48
ML_DISCORD_WEBHOOK_URL=https://discord.invalid/api/webhooks/0/stack-test
ML_BANNED_WORDS_FILE=/var/lib/musicletter/banned-words.txt
ML_CARD_CACHE_DIR=/var/lib/musicletter/cards
EOF
chmod 640 /etc/musicletter.env
echo "server 172.31.240.21:8083;" > /opt/musicletter/nginx-upstream/upstream.conf

echo "# 인프라(mysql, redis) → DB 사용자 → 앱(blue) → nginx"
cd /opt/musicletter/docker
docker compose up -d --wait mysql redis >/dev/null 2>&1
docker exec -i ml-mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" 2>/dev/null' <<SQL
CREATE DATABASE IF NOT EXISTS musicletter CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS 'musicletter'@'172.31.240.%' IDENTIFIED BY '$DB_PW';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, DROP, REFERENCES ON musicletter.* TO 'musicletter'@'172.31.240.%';
SQL
ML_IMAGE_BLUE=$IMAGE docker compose --profile app up -d --no-deps app-blue >/dev/null 2>&1
healthy=""
for _ in $(seq 1 90); do
  healthy=$(curl -fsS --max-time 2 http://127.0.0.1:8083/healthz 2>/dev/null) && break
  sleep 2
done
docker compose up -d nginx >/dev/null 2>&1
sleep 2

echo "# 결과"
if echo "$healthy" | grep -q '"db":"ok"' && echo "$healthy" | grep -q '"redis":"ok"'; then ok "슬롯 /healthz 가 db·redis ok"; else no "슬롯 /healthz: ${healthy:-응답 없음}"; dump_logs; fi
body=$(curl -s --max-time 5 http://127.0.0.1:8080/healthz || true)
expect "nginx(127.0.0.1:8080) 를 거쳐 /healthz" grep -q '"status":"ok"' <<<"$body"

code() { curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$@"; }
loc() { curl -s -o /dev/null -w '%{redirect_url}' --max-time 5 "$@"; }
tunnel_admin=$(code -H 'Host: localhost:8083' http://127.0.0.1:8080/admin)
expect "SSH 터널 흉내(CF 헤더 없음)는 관리 화면이 로그인으로 넘어간다(302, 게이트웨이가 관리 대역): $tunnel_admin" test "$tunnel_admin" = 302
expect "그 로그인 주소는 /login" grep -q '/login' <<<"$(loc -H 'Host: localhost:8083' http://127.0.0.1:8080/admin)"
public_admin=$(code -H 'Host: ml.example.test' -H 'X-Forwarded-For: 203.0.113.5' -H 'CF-Connecting-IP: 203.0.113.5' \
  -H 'X-Forwarded-Proto: https' http://127.0.0.1:8080/admin)
expect "cloudflared 흉내(CF 헤더)는 관리 화면 404: $public_admin" test "$public_admin" = 404
direct_slot=$(code -H 'Host: localhost:8083' http://127.0.0.1:8083/admin)
expect "호스트에서 슬롯 포트로 직접 들어와도(게이트웨이) 관리 화면은 로그인으로: $direct_slot" test "$direct_slot" = 302

# 접속 로그 IP 해시: 같은 이용자는 같고, 다른 이용자·터널은 서로 다르다.
pub() { curl -s -o /dev/null --max-time 5 -H 'Host: ml.example.test' -H "X-Forwarded-For: $1" -H "CF-Connecting-IP: $1" \
  -H 'X-Forwarded-Proto: https' -A "probe-$2" http://127.0.0.1:8080/p/terms; }
pub 203.0.113.5 a; pub 203.0.113.5 b; pub 198.51.100.9 c
curl -s -o /dev/null --max-time 5 -H 'Host: localhost:8083' -A probe-d http://127.0.0.1:8080/p/terms
sleep 1
# 접속 로그에는 쿼리가 남지 않아 User-Agent(ua=probe-*)로 요청을 가린다.
h() { grep -h "ua=probe-$1 " /var/log/musicletter/access.log 2>/dev/null | tail -1 | grep -o 'ip=[^ ]*' || true; }
ha=$(h a) hb=$(h b) hc=$(h c) hd=$(h d)
expect "접속 로그에 IP 해시가 남는다($ha)" test -n "$ha"
expect "같은 이용자 IP 는 같은 해시" test "$ha" = "$hb"
expect "다른 이용자 IP 는 다른 해시(게이트웨이 하나로 합쳐지지 않음)" test -n "$hc" -a "$ha" != "$hc"
expect "터널 요청은 이용자들과 다른 해시" test -n "$hd" -a "$hd" != "$ha" -a "$hd" != "$hc"

ports=$(docker ps --format '{{.Names}} {{.Ports}}')
expect "게시 포트가 모두 127.0.0.1 이다" sh -c "! echo \"$ports\" | grep -qE '0\.0\.0\.0|\[::\]|:::'"
expect "관리 포트 127.0.0.1:9083 /actuator/info" grep -q '"build"' <<<"$(curl -s --max-time 5 http://127.0.0.1:9083/actuator/info)"
noauth=$(docker exec ml-redis sh -c 'REDISCLI_AUTH= redis-cli ping 2>&1' || true)
expect "Redis default 사용자는 꺼져 있다($noauth)" sh -c "! echo \"$noauth\" | grep -q PONG"
outside=$(docker exec ml-redis sh -c "redis-cli --user musicletter --pass '$REDIS_PW' --no-auth-warning set other:x 1 2>&1" || true)
expect "앱 Redis 사용자는 ml:* 밖의 키를 못 쓴다" grep -q NOPERM <<<"$outside"
adduser -S -u 999 -H uid999 2>/dev/null || true
expect "호스트의 uid 999(컨테이너 redis 와 같은 번호, 홈서버의 dnsmasq)는 redis.conf 를 못 읽는다" \
  sh -c "! su -s /bin/sh uid999 -c 'cat /opt/musicletter/docker/redis/redis.conf' >/dev/null 2>&1"
expect "앱 로그 파일이 호스트 musicletter(997) 소유" test "$(stat -c %u /var/log/musicletter/app.log 2>/dev/null)" = 997

echo
echo "pass=$pass fail=$fail"
[ "$fail" -eq 0 ]
