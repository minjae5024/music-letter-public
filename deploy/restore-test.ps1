<#
.SYNOPSIS
  Google Drive 의 암호화 백업(ml-<날짜>.sql.gz.age)을 이 PC 의 Docker 로 풀어 임시 MySQL 8.4 에 넣고,
  마지막 마이그레이션과 주요 표의 행 수를 보여 준다(README "백업 복원" 3·5번). rclone·age 를 설치하지 않아도 된다:
  age 는 alpine 컨테이너 안에서 돌고, 개인키는 읽기 전용으로만 붙인다.

.DESCRIPTION
  1. Drive 웹에서 musicletter-backup 폴더의 ml-<날짜>.sql.gz.age 를 내려받는다.
  2. 비밀번호 관리자에서 백업 개인키를 잠시 파일로 꺼낸다(예: Downloads\musicletter-backup.key).
  3. 이 스크립트를 돌린다. 끝나면 임시 컨테이너와 복호화한 덤프를 지운다. 꺼낸 키 파일은 직접 지운다.
  스크립트는 키 내용과 덤프 내용을 화면에 쓰지 않는다.

.EXAMPLE
  .\deploy\restore-test.ps1 -AgeFile "$HOME\Downloads\ml-2026-10-31.sql.gz.age" -KeyFile "$HOME\Downloads\musicletter-backup.key"
#>
param(
  [Parameter(Mandatory = $true)][string]$AgeFile,
  [Parameter(Mandatory = $true)][string]$KeyFile
)
# 네이티브 명령(docker)의 stderr 를 오류로 바꾸지 않게 Continue 로 두고 종료 코드를 직접 본다(Windows PowerShell 5.1).
$ErrorActionPreference = 'Continue'
$age = (Resolve-Path -LiteralPath $AgeFile).Path
$key = (Resolve-Path -LiteralPath $KeyFile).Path
$work = Join-Path $env:TEMP ('ml-restore-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
New-Item -ItemType Directory -Path $work | Out-Null
$name = 'ml-restore'
$pw = [guid]::NewGuid().ToString('N')

function Fail($msg) { throw $msg }

try {
  docker info --format '{{.ServerVersion}}' | Out-Null
  if ($LASTEXITCODE -ne 0) { Fail 'Docker 가 켜져 있지 않아요. Docker Desktop 을 켠 뒤 다시 돌려 주세요.' }

  Write-Host '1/4 복호화(age, 컨테이너 안)'
  $ageDir = Split-Path -Parent $age; $ageName = Split-Path -Leaf $age
  $keyDir = Split-Path -Parent $key; $keyName = Split-Path -Leaf $key
  docker run --rm -v "${ageDir}:/in:ro" -v "${keyDir}:/key:ro" -v "${work}:/out" alpine:3.20 `
    sh -c "apk add --no-cache age >/dev/null && age -d -i '/key/$keyName' -o /out/dump.sql.gz '/in/$ageName'"
  if ($LASTEXITCODE -ne 0) { Fail '복호화하지 못했어요. 백업 파일과 개인키가 맞는지 확인해 주세요.' }

  Write-Host '2/4 임시 MySQL 8.4 띄우기'
  docker rm -f $name *> $null
  docker run -d --name $name -e "MYSQL_ROOT_PASSWORD=$pw" -e MYSQL_DATABASE=musicletter mysql:8.4 | Out-Null
  if ($LASTEXITCODE -ne 0) { Fail '임시 MySQL 을 띄우지 못했어요.' }
  $ready = $false
  for ($i = 0; $i -lt 60; $i++) {
    Start-Sleep -Seconds 2
    docker exec -e "MYSQL_PWD=$pw" $name mysql -uroot -e 'SELECT 1' musicletter *> $null
    if ($LASTEXITCODE -eq 0) { $ready = $true; break }
  }
  if (-not $ready) { Fail '임시 MySQL 이 2분 안에 뜨지 않았어요.' }

  Write-Host '3/4 덤프 넣기'
  docker cp (Join-Path $work 'dump.sql.gz') "${name}:/tmp/dump.sql.gz" | Out-Null
  docker exec -e "MYSQL_PWD=$pw" $name sh -c 'gunzip -c /tmp/dump.sql.gz | mysql -uroot musicletter'
  if ($LASTEXITCODE -ne 0) { Fail '덤프를 넣지 못했어요(위 오류 참고).' }

  Write-Host '4/4 확인: 마지막 마이그레이션과 행 수(운영 화면·백업 시점과 비교)'
  docker exec -e "MYSQL_PWD=$pw" $name mysql -uroot -t musicletter -e "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1; SELECT (SELECT COUNT(*) FROM member) AS members, (SELECT COUNT(*) FROM music_box) AS boxes, (SELECT COUNT(*) FROM letter) AS letters, (SELECT COUNT(*) FROM report) AS reports;"
  if ($LASTEXITCODE -ne 0) { Fail '확인 쿼리가 실패했어요.' }
  Write-Host '복원 시험 성공.'
}
finally {
  docker rm -f $name *> $null
  Remove-Item -Recurse -Force -LiteralPath $work -ErrorAction SilentlyContinue
  Write-Host "임시 컨테이너와 복호화한 덤프를 지웠어요. 꺼낸 개인키 파일($key)은 직접 지워 주세요."
}
