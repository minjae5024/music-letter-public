# Windows 에서 플레이북을 돌리는 Ansible 실행 이미지(run.ps1 이 만든다). 운영 이미지와 상관없다.
FROM python:3.12-slim

RUN apt-get update \
    && apt-get install -y --no-install-recommends openssh-client \
    && rm -rf /var/lib/apt/lists/* \
    && pip install --no-cache-dir "ansible-core>=2.18,<2.19" \
    && mkdir -m 700 /root/.ssh

COPY requirements.yml /tmp/requirements.yml
RUN ansible-galaxy collection install -r /tmp/requirements.yml
