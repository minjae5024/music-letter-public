# 플레이북을 Docker 컨테이너의 Ansible 로 돌린다(README "서버 준비"). Windows 에서 Ansible 은 WSL·Docker 안에서만 돈다.
#   .\deploy\ansible\run.ps1 site.yml --check --diff --ask-vault-pass -K    바뀔 것만 보기
#   .\deploy\ansible\run.ps1 site.yml --tags observability --ask-vault-pass -K
#   .\deploy\ansible\run.ps1 site.yml --syntax-check
# 인자는 ansible-playbook 에 그대로 넘긴다. vault·sudo 비밀번호는 컨테이너 안에서 묻는다(파일·명령줄에 두지 않는다).
# 관리 키(~/.ssh/musicletter_admin)와 known_hosts 는 읽기 전용으로 붙인 뒤 컨테이너 안에서 600 으로 복사한다
# (Windows 에서 붙인 파일은 권한이 넓어 ssh 가 키를 거절한다). inventory.yml 의 ansible_ssh_private_key_file 은
# /root/.ssh/musicletter_admin 이다.
param([Parameter(ValueFromRemainingArguments = $true)][string[]]$PlaybookArgs)
$ErrorActionPreference = 'Stop'

$here = Split-Path -Parent $MyInvocation.MyCommand.Path   # deploy/ansible
$deploy = Split-Path -Parent $here                        # deploy
$key = Join-Path $HOME '.ssh\musicletter_admin'
$knownHosts = Join-Path $HOME '.ssh\known_hosts'
$image = 'ml-ansible-ctl'

foreach ($f in @($key, (Join-Path $here 'inventory.yml'))) {
    if (-not (Test-Path $f)) { throw "$f 이 없다(README `"서버 준비`" 2번)." }
}

# requirements.yml·Dockerfile 이 바뀌면 다시 만든다(같으면 캐시를 쓴다).
docker build -q -t $image $here | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Ansible 이미지를 만들지 못했다." }

$mounts = @('-v', "${deploy}:/work/deploy", '-v', "${key}:/tmp/ssh/admin_key:ro")
if (Test-Path $knownHosts) { $mounts += @('-v', "${knownHosts}:/tmp/ssh/known_hosts:ro") }

$prepare = 'install -m 600 /tmp/ssh/admin_key /root/.ssh/musicletter_admin && ' +
           '{ [ ! -f /tmp/ssh/known_hosts ] || install -m 644 /tmp/ssh/known_hosts /root/.ssh/known_hosts; } && ' +
           'exec ansible-playbook "$@"'
# 비밀번호를 물으려면 터미널이 있어야 한다. 출력을 넘겨받는 곳(파이프·도구)에서는 -t 를 빼야 docker 가 거절하지 않는다.
$tty = if ([Console]::IsInputRedirected -or [Console]::IsOutputRedirected) { '-i' } else { '-it' }
# Windows 에서 붙인 폴더는 누구나 쓸 수 있는 것으로 보여 Ansible 이 그 안의 ansible.cfg 를 읽지 않는다. 경로를 직접 준다.
docker run --rm $tty @mounts -e ANSIBLE_CONFIG=/work/deploy/ansible/ansible.cfg -w /work/deploy/ansible $image `
    sh -c $prepare ansible-playbook @PlaybookArgs
exit $LASTEXITCODE
