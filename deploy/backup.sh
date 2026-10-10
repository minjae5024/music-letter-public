#!/usr/bin/env bash
# 매일 03:30 root cron: 30 3 * * * /opt/musicletter/backup.sh
# 배포 직전에는 deploy.sh 가 "backup.sh pre-deploy" 로 부른다(ml-pre-deploy-<날짜>-<시각>.sql.gz).
# musicletter 스키마 덤프(7일 보관). Redis는 세션·캐시·카운터뿐이라 백업하지 않는다.
# 월 1회 로컬 Docker MySQL에 복원해 Flyway 버전과 행 수를 확인한다.
set -euo pipefail
DIR=/var/backups/musicletter
case "${1:-daily}" in
  daily) NAME="ml-$(date +%F).sql.gz" ;;
  pre-deploy) NAME="ml-pre-deploy-$(date +%F-%H%M%S).sql.gz" ;;
  *)
    echo "usage: backup.sh [pre-deploy]" >&2
    exit 2
    ;;
esac
mkdir -p "$DIR"
chmod 700 "$DIR"
# 덤프가 중간에 실패하면 반쪽 파일을 남기지 않는다(set -o pipefail 로 mysqldump 실패도 잡는다).
TMP="$DIR/.$NAME.tmp"
trap 'rm -f "$TMP"' EXIT
mysqldump --single-transaction --routines --no-tablespaces musicletter | gzip > "$TMP"
mv -f "$TMP" "$DIR/$NAME"
find "$DIR" -name 'ml-*.sql.gz' -mtime +7 -delete
