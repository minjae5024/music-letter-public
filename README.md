# Music Letter

> 개인 프로젝트, 1인, 2026.10.05–운영 중, [music-letter.cloud](https://music-letter.cloud)

SNS에 걸어 둔 내 링크로 누구나 로그인 없이 노래 한 곡과 100자 편지를 익명으로 보낼 수 있는 웹 서비스입니다.

- 소셜 로그인 한 번과 제목 한 줄로 내 링크(뮤직박스)를 만들어 인스타그램, 스레드에 겁니다.
- 링크를 연 사람은 가입 없이 노래와 짧은 편지를 보냅니다.
- 받은 편지마다 공개 여부를 정하고 공개한 편지는 링크 미리보기와 스토리 카드로 공유합니다.

## 화면

| 첫 화면 | 보내기 화면 |
| --- | --- |
| <img src="docs/screenshots/01-landing.png" width="260" alt="Music Letter 첫 화면"> | <img src="docs/screenshots/02-send.png" width="260" alt="노래와 편지를 보내는 화면"> |

## 1. 왜 만들었나

프로필 링크로 친구의 말을 받는 서비스는 보내는 사람의 부담이 적어야 퍼집니다. 받는 사람은 무엇을 공개할지 직접 정할 수 있어야 합니다. 그래서 보내기는 가입 없이 세 칸으로 줄이고, 공개는 편지마다 주인이 정하게 했습니다.

1. Music Letter에서 뮤직박스를 만들고 링크를 SNS 프로필에 걸어 둡니다.
2. 링크를 연 사람은 가입 없이 노래 제목과 가수, 100자 편지를 적어 보냅니다. 유튜브 검색이나 링크로 영상을 고를 수도 있습니다.
3. 주인은 수신함에서 노래를 듣고 편지마다 공개, 숨김, 삭제를 정합니다. 공개한 편지는 카드 이미지로 다시 공유합니다.

## 2. Key Features

| 영역 | 기능 |
| --- | --- |
| 뮤직박스 | 소셜 로그인 3종(카카오, Google, 네이버), 한 사람이 여러 박스, 지정한 날까지 내용을 숨기는 봉인, 편지 받기 잠시 멈춤 |
| 보내기 | 익명 또는 별명, 노래 직접 입력과 유튜브 검색, 링크 붙여넣기, 100자 편지 |
| 수신함과 공개 | 편지 타일과 재생 모달, 편지별 공개, 숨김, 삭제, 링크 미리보기(2:1)와 스토리(9:16) 카드 |
| 알림 | 새 편지와 봉인 열림을 이메일 또는 카카오톡으로, 박스마다 20분 단위로 묶어 발송 |
| 악용 방지 | 발신 제한(쿨다운, 하루 한도, 분당 한도), 금칙어와 연락처 필터, 봇 확인(Turnstile), 신고와 발신자 차단 |
| 운영 | 관리 화면(VPN 대역에서만), 숨김, 30일 임시조치, 삭제, 디스코드 운영 경보, 보관 기간 지난 정보 매일 정리 |

## 3. Tech Stack

| 계층 | 기술 |
| --- | --- |
| 웹 | ![React 19](https://img.shields.io/badge/React%2019-61DAFB?style=flat-square&logo=react&logoColor=20232A) ![TypeScript 7](https://img.shields.io/badge/TypeScript%207-3178C6?style=flat-square&logo=typescript&logoColor=white) ![Vite 8](https://img.shields.io/badge/Vite%208-646CFF?style=flat-square&logo=vite&logoColor=white) ![React Router 7](https://img.shields.io/badge/React%20Router%207-B73A3F?style=flat-square&logo=reactrouter&logoColor=white) |
| 백엔드 | ![Java 21](https://img.shields.io/badge/Java%2021-A55718?style=flat-square) ![Spring Boot 4.2](https://img.shields.io/badge/Spring%20Boot%204.2-427B19?style=flat-square&logo=springboot&logoColor=white) ![Spring Security](https://img.shields.io/badge/Spring%20Security-427B19?style=flat-square&logo=springsecurity&logoColor=white) ![Spring Session](https://img.shields.io/badge/Spring%20Session-427B19?style=flat-square) ![JPA](https://img.shields.io/badge/JPA-59666C?style=flat-square&logo=hibernate&logoColor=white) ![Flyway](https://img.shields.io/badge/Flyway-B52325?style=flat-square&logo=flyway&logoColor=white) |
| 데이터 | ![MySQL 8.4](https://img.shields.io/badge/MySQL%208.4-3E6E93?style=flat-square&logo=mysql&logoColor=white) ![Redis 7.4](https://img.shields.io/badge/Redis%207.4-DC382D?style=flat-square&logo=redis&logoColor=white) |
| 인프라 / CI | ![Docker Compose](https://img.shields.io/badge/Docker%20Compose-1866B5?style=flat-square&logo=docker&logoColor=white) ![nginx](https://img.shields.io/badge/nginx-007E39?style=flat-square&logo=nginx&logoColor=white) ![Cloudflare Tunnel](https://img.shields.io/badge/Cloudflare%20Tunnel-B5520C?style=flat-square&logo=cloudflare&logoColor=white) ![GitHub Actions](https://img.shields.io/badge/GitHub%20Actions-1F6FD0?style=flat-square&logo=githubactions&logoColor=white) ![GHCR](https://img.shields.io/badge/GHCR-24292F?style=flat-square&logo=github&logoColor=white) ![Ansible](https://img.shields.io/badge/Ansible-C10000?style=flat-square&logo=ansible&logoColor=white) ![Tailscale](https://img.shields.io/badge/Tailscale-242424?style=flat-square&logo=tailscale&logoColor=white) |
| 관측 | ![Grafana Cloud](https://img.shields.io/badge/Grafana%20Cloud-B54E00?style=flat-square&logo=grafana&logoColor=white) ![Prometheus 지표](https://img.shields.io/badge/Prometheus%20%EC%A7%80%ED%91%9C-B53F1F?style=flat-square&logo=prometheus&logoColor=white) |
| 테스트 | ![JUnit 6](https://img.shields.io/badge/JUnit%206-A22C39?style=flat-square&logo=junit5&logoColor=white) ![Testcontainers](https://img.shields.io/badge/Testcontainers-291A3F?style=flat-square) ![GreenMail](https://img.shields.io/badge/GreenMail-59666C?style=flat-square) |
| 외부 연동 | YouTube Data API, 소셜 로그인(카카오, Google, 네이버), 카카오톡 메시지 |

## 4. Architecture

```mermaid
flowchart LR
    User["브라우저(React)"] --> CF["Cloudflare(Tunnel, Turnstile)"]
    CF --> Proxy["nginx"]
    Proxy -->|"업스트림 한 줄로 전환"| App["Spring Boot(blue, green)"]
    App --> DB[("MySQL")]
    App --> Redis[("Redis(세션, 발신 제한, 작업 락)")]
    App -->|"노래 검색"| YT["YouTube Data API"]
    App -->|"알림"| Notify["이메일, 카카오톡"]
    GHA["GitHub Actions"] -->|"GHCR 이미지, Tailscale SSH"| Deploy["deploy.sh"]
    Deploy -->|"쉬는 슬롯 기동, 헬스 체크"| App
```

- Spring Boot가 소셜 로그인과 세션, 박스와 편지, 신고와 관리 기능을 맡고, 빌드한 React 화면과 링크 미리보기용 메타 태그도 함께 내려줍니다.
- Redis에 세션, 발신 제한 카운터, 예약 작업 락을 둡니다. 발신 제한은 Lua 스크립트로 한도 확인과 증가를 한 번에 처리합니다. 두 슬롯이 함께 떠 있는 동안에는 락을 잡은 한쪽에서만 예약 작업이 돕니다.
- 알림은 편지를 저장하는 트랜잭션에서 아웃박스 행으로 함께 남깁니다. 워커가 이 행을 `SKIP LOCKED`로 가져가 트랜잭션 밖에서 보내고, 실패하면 간격을 늘려 다시 시도합니다.
- main에 push하면 GitHub Actions가 빌드와 테스트를 거쳐 GHCR에 이미지를 올리고, Tailscale VPN으로 서버에 접속해 `deploy.sh`를 실행합니다. 스크립트는 쉬는 슬롯을 띄워 헬스 체크를 통과하면 nginx 업스트림을 바꾸고, 실패하면 기존 슬롯을 그대로 둡니다.

[운영 문서(로컬 실행, 배포, 서버 준비, 관측, 백업)](docs/operations.md), [DB 마이그레이션](src/main/resources/db/migration), [배포 시험](deploy/test)

## 5. 설계 판단과 문제 해결

### 블루그린 배포와 컨테이너 전환

- 처음에는 jar 하나를 systemd로 돌려서 배포할 때마다 재시작하는 수십 초 동안 서비스가 끊겼습니다. AI 에이전트는 nginx와 Docker가 필요 없다고 답했지만, "기존 구조를 고려하지 않고 실무 수준인지" 다시 판단하게 하자 결론이 바뀌었습니다.
- nginx 업스트림 한 줄을 바꿔 전환하는 블루그린 배포를 도입했습니다. 같은 서버의 다른 서비스와 함께 쓰던 MySQL, Redis에서는 데이터를 떼어 전용 컨테이너로 옮겼습니다. 에이전트가 위험이 가장 작다고 낸 안(앱만 호스트 네트워크) 대신 nginx까지 브리지 네트워크로 격리했습니다.
- 브리지 네트워크에서는 모든 요청이 게이트웨이 IP 하나에서 온 것으로 보여, IP별 발신 제한에서 모든 이용자가 한 사람으로 묶입니다. 신뢰 프록시 대역을 설정하고, Docker 환경에서 도는 통합 테스트로 이용자 IP가 구분되는지 확인했습니다([`DockerFrontIntegrationTest`](src/test/java/kr/musicletter/web/DockerFrontIntegrationTest.java)).
- 실서버를 전환할 때 테이블 16개의 행 수와 Redis 키 27개가 옮기기 전과 일치했고, 쓰기를 멈춘 시간은 스크립트 측정으로 약 26초였습니다. 슬롯 전환 순간의 요청 끊김은 측정하지 않았습니다.

### 롤백을 깨지 않는 마이그레이션

- 블루그린에서는 이전 버전이 서비스하는 동안 새 버전의 Flyway 마이그레이션이 실행됩니다. 이전 버전이 읽는 열을 같은 배포에서 지우면 전환 중 조회와 롤백이 깨집니다.
- 그래서 쓰지 않게 된 열은 그 열을 읽지 않는 버전을 먼저 배포하고([`01e0441`](https://github.com/minjae5024/music-letter-public/commit/01e0441d60e969196ea3bef750b43a69b17ac604)), 다음 배포에서 지웠습니다([`e6bd3bb`](https://github.com/minjae5024/music-letter-public/commit/e6bd3bb11b0eac76fd5418494b658f82d8af4875), [`V9__drop_letter_review_hold.sql`](src/main/resources/db/migration/V9__drop_letter_review_hold.sql)).

### AI가 만든 보강 브랜치의 출시 전 검증

- 발신 제한은 한도를 확인만 하고 편지를 저장한 뒤에 카운터를 늘리는 순서여서 같은 발신자가 동시에 보내면 모든 요청이 한도를 통과했습니다. 다른 AI 에이전트가 저장 직전에 Redis Lua 스크립트 한 번으로 확인과 증가를 함께 하도록 고쳤고([`f2dae09`](https://github.com/minjae5024/music-letter-public/commit/f2dae09820dbefd2f9143d8174d43ab24710f817), [`RateLimiter.java`](src/main/java/kr/musicletter/infra/redis/RateLimiter.java)), 같은 보내기의 재전송 처리를 더했습니다([`82fe443`](https://github.com/minjae5024/music-letter-public/commit/82fe443f2f018a67e9087cfe06570fa425239966)).
- 운영에 넣기 전에 다른 검토 에이전트에 "기존 결정을 고려하지 않는다면 합리적인지" 두 차례 다시 검토하게 해 결함 다섯 개를 더 찾았습니다.
  - 첫 검토([`5735dfe`](https://github.com/minjae5024/music-letter-public/commit/5735dfeabf9474d9c84f0478e8599d3659069f52)): 썸네일 받기가 카드 렌더 슬롯을 묶는 문제
  - 두 번째 검토([`01e0441`](https://github.com/minjae5024/music-letter-public/commit/01e0441d60e969196ea3bef750b43a69b17ac604)): 재전송 요청이 봇 확인을 건너뛰던 문제, 차단된 발신자의 결과를 제출 키만으로 기억하던 문제, 롤백을 깨는 열 삭제, Range 요청에서 카드 스트림을 다시 읽다가 나던 500 오류
- 회귀 테스트 3개가 고치기 전 코드에서 실패하는 것을 확인했습니다. 같은 발신자가 8개 스레드로 동시에 보내도 한 통만 저장되는지는 통합 테스트로 확인했습니다([`SendLetterIntegrationTest`](src/test/java/kr/musicletter/flow/SendLetterIntegrationTest.java)). 부하 시험은 하지 않았습니다.

### 신고만으로 공개를 내리지 않기

- 사유가 개인정보이거나 서로 다른 회원 두 명이 신고하면 공개를 자동으로 멈추는 규칙이 있었습니다. 그런데 가입이 소셜 로그인 하나로 끝나기 때문에 계정 몇 개만 있으면 남의 공개 목록을 비울 수 있었습니다.
- 그래서 신고는 저장해 운영자에게 알리기만 하고, 숨김, 30일 임시조치, 삭제, 기각은 운영자가 정하게 했습니다. 운영자가 한 명이라 약관과 처리방침의 '24시간 안에 조치' 약속도 뺐습니다([`703efc9`](https://github.com/minjae5024/music-letter-public/commit/703efc9a371411e65e2b677e91ba617e701a4bd2), 약관 [`569e1bb`](https://github.com/minjae5024/music-letter-public/commit/569e1bb8510a97f2593b555a4633850554ad3d30)).

## 6. 검증

- 자동 테스트: 단위 테스트와 Testcontainers로 실제 MySQL, Redis를 띄우는 통합 테스트를 둡니다. 2026-11-30 기준 단위 330개, 통합 199개가 통과했습니다([`753eba3`](https://github.com/minjae5024/music-letter-public/commit/753eba3192e66b7c80ed07aee7c2e05ef618b513)). 통합 테스트는 동시 발신 순번, 발신과 공개가 겹칠 때의 편지 수, 멱등 처리, 발신 제한, 차단을 실제 DB 상태로 확인합니다.
- CI: PR과 브랜치 push마다 빌드와 테스트를 돌리고([`ci.yml`](.github/workflows/ci.yml)), main 배포도 테스트를 통과해야 이미지를 만듭니다. 불안정한 테스트 하나 때문에 배포가 멈춘 적도 있습니다(고친 커밋 [`1817596`](https://github.com/minjae5024/music-letter-public/commit/1817596747e79607ab7b456a2b09d16950327dc2)).
- 배포 스크립트: docker를 가짜 명령으로 바꿔 돌리는 시험과, 운영 스택을 Linux Docker 안에 띄우는 시험으로 확인합니다.
- AI가 만든 코드: 수정 전에 에이전트에게 계획부터 받아 범위를 정합니다. 결과는 다른 검토 에이전트가 다른 기준으로 검토하게 하고, 결함을 고치면 회귀 테스트가 고치기 전 코드에서 실패하는지 확인합니다. 서버 작업은 확인 실행(Ansible `--check --diff`, 지울 대상 목록) 결과를 본 뒤 직접 실행하고, 비밀값은 에이전트에게 넘기지 않고 서버 터미널에 입력합니다.
- 실기기: 로그인 제공자 세 곳의 가입부터 보내기까지의 흐름, 링크 미리보기 카드, 인앱 브라우저, 신고, 카카오 알림을 확인했습니다.
- 화면은 타입 검사(`tsc`)만 하고 자동 테스트는 없습니다.

## 7. 다시 만든다면

- 첫 버전을 로컬에서 만든 뒤 한 커밋(파일 561개)으로 올렸습니다. 처음부터 작은 단위로 커밋하고 PR로 검토 기록을 남기겠습니다.
- 보내기와 수신함 같은 주요 화면 흐름부터 자동 테스트와 린트를 두겠습니다.
- 슬롯 전환 순간의 끊김, 두 슬롯이 함께 뜰 때의 메모리, 부하를 측정하지 않았습니다. 배포 구조를 더 바꾸기 전에 이것부터 측정하겠습니다.
- 롤백 명령은 시험 하네스에서만 확인했고 운영에서는 아직 써 보지 않았습니다.

## 이민재(minjae5024) 담당

1인 개인 프로젝트입니다. 로그인 방식, 편지별 공개, 봉인, 발신 제한 수치, 신고 기준, 보관 기간 같은 정책을 정했고, 배포 구조와 컨테이너 전환의 범위를 결정했습니다. 서버 적용과 운영 배포 승인, 실기기 확인도 맡았습니다. 코드와 테스트, 원인 진단은 대부분 AI 코딩 에이전트(Claude Code)가 맡았고, 그 결과는 다른 검토 에이전트에 검토시킨 뒤 근거를 확인해 채택하거나 기각했습니다.

| 영역 | 경로 |
|---|---|
| 발신 제한(Redis Lua) | [`src/main/java/kr/musicletter/infra/redis/RateLimiter.java`](src/main/java/kr/musicletter/infra/redis/RateLimiter.java) |
| 보내기 흐름(제한, 차단, 재전송) | [`src/main/java/kr/musicletter/app/letter/SendLetterService.java`](src/main/java/kr/musicletter/app/letter/SendLetterService.java) |
| 알림 아웃박스 | [`src/main/java/kr/musicletter/app/notify/OutboxWorker.java`](src/main/java/kr/musicletter/app/notify/OutboxWorker.java) |
| 블루그린 배포 | [`deploy/deploy.sh`](deploy/deploy.sh), [`.github/workflows/deploy.yml`](.github/workflows/deploy.yml), [`deploy/test`](deploy/test) |
| 서버 구성 | [`deploy/ansible`](deploy/ansible) |
| 화면 | [`frontend/src`](frontend/src) |

| 커밋 | 내용 |
|---|---|
| [`9bc91ad`](https://github.com/minjae5024/music-letter-public/commit/9bc91ad15a2ad867f3adc438f88ca3bc97ea7167) | nginx 기반 블루그린 배포 |
| [`aa7b9a0`](https://github.com/minjae5024/music-letter-public/commit/aa7b9a0ffa425902831ddfc2fc5ed70747736e82), [`3a46733`](https://github.com/minjae5024/music-letter-public/commit/3a4673323d797dfafdd46c970ada8093e61a5d63) | Grafana Alloy 관측 구성, Ansible 서버 구성 플레이북 |
| [`78e2e1f`](https://github.com/minjae5024/music-letter-public/commit/78e2e1f5fe9d2bfeda5ce3682605943d4b521f94), [`5b1f476`](https://github.com/minjae5024/music-letter-public/commit/5b1f4766c6ec86ee5e6477069cf949037f32404a) | 브리지 네트워크 운영 스택, 컨테이너 블루그린 배포와 GHCR 워크플로 |
| [`dd8e966`](https://github.com/minjae5024/music-letter-public/commit/dd8e96659d247ea710bb80c66b7273bf6555dbc6) | 호스트 구성을 컨테이너 스택으로 옮기는 전환 스크립트 |
| [`01e0441`](https://github.com/minjae5024/music-letter-public/commit/01e0441d60e969196ea3bef750b43a69b17ac604), [`e6bd3bb`](https://github.com/minjae5024/music-letter-public/commit/e6bd3bb11b0eac76fd5418494b658f82d8af4875) | 출시 전 검토로 찾은 결함 수정, 열 삭제를 다음 배포로 분리 |

## 공개 사본

운영 중인 비공개 저장소의 공개 사본입니다. 코드와 커밋 순서, 날짜는 운영 저장소와 같습니다. 이 사본은 Actions를 꺼 두었고, 배포는 운영 저장소에서 합니다. 공개하면서 바꾼 것은 다음과 같습니다.

- 이 README를 소개용으로 새로 쓰고, 원래 README(운영 문서)는 [docs/operations.md](docs/operations.md)로 옮겼습니다. 코드 주석의 'README "…"'는 옮긴 운영 문서의 절을 가리킵니다.
- 작성자 이름을 하나로 맞췄습니다(같은 계정에 이름이 두 개였습니다).
- 60자가 넘는 커밋 제목 10개를 줄이고, 원래 제목은 본문 첫 문단으로 옮겼습니다.
- 커밋 11개의 공동 작성자(Claude) 줄을 지우고, AI 활용은 위 '담당'과 '검증'에 밝혔습니다.
- 운영 내부 정보(내부 주소, 알림 메일 주소, 보안상 받아들인 위험 목록)를 뺐습니다.
- Dependabot이 이 사본에 PR을 열지 않게 했습니다(`open-pull-requests-limit: 0`).
