#!/usr/bin/env bash
# 컨테이너 MySQL(ml-mysql)의 musicletter 스키마를 root 로 연다. 예전 호스트의 `sudo mysql musicletter` 자리.
#   sudo /opt/musicletter/ml-sql.sh                       대화형
#   sudo /opt/musicletter/ml-sql.sh -e "SELECT ..."       한 문장
#   gunzip -c dump.sql.gz | sudo /opt/musicletter/ml-sql.sh   덤프 복원(README "백업 복원")
# 루트 비밀번호는 컨테이너 환경(MYSQL_ROOT_PASSWORD, /etc/musicletter/mysql.env)에서 MYSQL_PWD 로 넘긴다(명령줄에 남기지 않는다).
set -euo pipefail
if [ -t 0 ]; then tty=(-it); else tty=(-i); fi
exec docker exec "${tty[@]}" ml-mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot musicletter "$@"' ml-sql "$@"
