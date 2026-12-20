# Music Letter

내 뮤직박스 링크를 인스타그램·스레드에 걸어 두면, 링크를 받은 사람이 로그인 없이 노래 한 곡과 100자 편지를 익명(또는 별명)으로 보내는 서비스다.

> **공개 사본**: 운영 중인 비공개 저장소의 공개 사본이다. 코드와 커밋 순서, 날짜는 운영 저장소와 같고, 공개하면서 아래만 바꿨다. 이 사본에서는 배포 워크플로를 돌리지 않는다.
> - 작성자 이름을 하나로 맞췄다(같은 계정에 이름이 두 개였다).
> - 60자가 넘는 커밋 제목 10개를 줄이고, 원래 제목은 본문 첫 문단으로 옮겼다.
> - 커밋 11개의 공동 작성자(Claude) 줄을 지우고, AI 활용은 아래 '개발 방식'에 한 번 밝혔다.
> - 운영 내부 정보(내부 주소, 알림 메일 주소, 보안상 받아들인 위험 목록)를 뺐다.

## 개발 방식

- 코드와 테스트, 원인 진단의 대부분은 AI 코딩 에이전트(Claude Code)가 했다.
- 무엇을 만들지와 정책(발신 제한, 신고 처리 기준), 설계 결정, 병합은 직접 정했다. 에이전트의 결과는 다른 세션에 검토시키고 근거를 직접 확인했다.
- 운영 배포와 서버 작업, 데이터 삭제는 에이전트가 준비하고 점검하면 직접 승인해 실행했다.
- 첫 커밋(2026-10-11)은 로컬에서 만든 첫 판을 한 번에 올린 것이다.

## 기능

- 소셜 로그인(카카오·Google·네이버, 키가 있는 것만 켜짐). 처음 로그인하면 만 14세 이상 확인과 약관 동의를 받는다.
- 뮤직박스는 한 사람이 여러 개 만들 수 있다. 날짜 봉인을 걸면 그날까지 곡 수와 도착 시각만 보이고, 일찍 열 수도 있다.
- 공유한 박스 링크(`/b/{slug}`)를 열면 바로 노래 보내기 화면이다. 주인이 공개한 노래 목록은 `/b/{slug}/songs`에 있다.
- 보내는 사람은 노래 제목과 가수를 직접 적어 보내는 것이 기본이다(가수는 선택). 유튜브 영상으로 고르고 싶으면 검색(YouTube Data API v3)이나 링크 붙여넣기를 쓴다. 미리듣기는 youtube-nocookie 임베드다. 검색·링크 확인(`/api/yt/*`)은 보내기 화면이 준 토큰(박스와 이 브라우저의 발신자 쿠키에 묶임, 6시간)이 있어야 하고, 쿼터를 쓰는 검색(캐시에 없는 검색)은 IP당 하루 한도가 있다(`ML_YT_IP_SEARCH_DAILY_LIMIT`, 기본 15·운영 50, 넘으면 그 IP 만 직접 적기로 안내한다). 연령 제한·라이브·어린이용(madeForKids)·퍼가기 금지 영상은 받지 않는다. 편지의 영상 정보는 매일 04:30 에 25일 지난 것을 다시 받고(편지가 아니라 영상 ID 마다 한 번 받아 그 영상을 담은 편지 전부에 넣으므로 비용은 서로 다른 영상 수를 따른다. 한 번에 하루 유닛 한도의 1/10 까지, 20분 안. 다 받지 못했는데 3일 안에 지워질 편지가 남으면 디스코드로 알린다), 29일 안에 다시 받지 못하면 영상 ID까지 지운다(신고에 복사한 영상 ID도 같은 기준). 새 편지 알림에는 곡명을 넣지 않는다.
- 편지마다 공개(곡+메시지)·숨김·삭제를 정한다. 공개한 편지는 박스 페이지와 OG 카드(2:1)·스토리 카드(9:16)로 나간다. 박스도 링크 미리보기(2:1)와 스토리(9:16, 유튜브 데이터 없음) 카드가 있다. 카드의 유튜브 썸네일 사용은 쿼터 감사에서 확인받는다.
- 새 편지·봉인 열림은 이메일(Gmail SMTP) 또는 카카오톡 나에게 보내기로 알린다. 새 편지 알림은 박스마다 묶는다: 한동안 조용하던 박스의 첫 통은 바로, 그 뒤 20분 안에 온 편지는 모아서 "N통 더" 한 번(편지가 계속 오면 20분마다), 박스마다 하루 20번까지. 박스를 지우면 모아 두던 알림은 보내지 않는다. 보낸 사람은 "주인이 열면 한 번 알림"을 신청할 수 있다(알린 뒤, 또는 편지·박스가 지워지면 그 이메일을 바로 지운다).
- 메일을 쓸 수 없을 때는 `ML_MAIL_MODE=disabled`로 띄운다(Gmail 계정 준비 전). 이메일 알림·이메일 인증·발신자의 "열면 알림" 신청·신고 결과 메일이 화면에서 모두 숨고 API 는 거부한다. 이메일 알림을 골라 둔 회원은 그동안 알림을 받지 않지만 주소와 선택은 지우지 않아 다시 켜면 그대로 돌아온다("설정").
- 주인은 박스 설정에서 편지 받기를 잠시 멈출 수 있다(봉인 중에도). 멈춘 동안 보내기 화면에 안내가 보이고 보내기는 409다. "오늘 들어온 편지 모두 숨기기"도 봉인 중에 쓸 수 있다.
- 발신 제한(발신자→박스 하루 5통, IP→박스 20통, 박스 300통, 10초 쿨다운, IP 분당 10회 시도, 전체 분당 120통)과 필터(금칙어·반복·링크·연락처·메신저 아이디, 별명의 운영자·서비스 사칭)가 있다. 전체 분당 한도와 하루 한도는 필터·영상 확인을 지난 보내기만 센다(차단된 발신자의 저장하지 않는 보내기도 차단을 드러내지 않게 똑같이 센다): 저장 직전에 쿨다운 자리와 카운터를 Redis Lua 한 번으로 확인하고 세며(동시에 몰려도 한도를 넘지 않는다), 저장에 실패하면 되돌린다. IP 기준 제한·기록은 IPv6면 /64 단위다. 보내기 화면 자료(`GET /api/boxes/{slug}`)는 IP 분당 1,200번까지 주고 방문 지표는 그중 30번까지만 남긴다. 전체 분당·박스 하루 한도에 걸리면 디스코드로 알린다(박스 하루 한도는 박스마다 하루 한 번). Turnstile 키를 넣으면 처음 보내는 브라우저(30일 안에 확인을 통과한 적 없음), 한도에 가까운 경우, IP 제한에 걸린 경우에만 봇 확인을 요구한다. 통과하면 IP 제한만 풀리고 쿠키·박스·전체 제한은 그대로다. 키가 비면 확인 없이 돈다.
- 보낸 편지는 보낸 사람이 고치거나 지울 수 없다(문의 메일로 요청해도). 보내기 버튼 위에 공개될 수 있다는 점과 보관하는 정보를 알린다.
- 별명은 공개 화면과 카드에 "(별명)"으로 표시한다(보낸 사람이 직접 적은 이름).
- 신고(수신자·공개, 모달 창), 관리자 조치(숨김·30일 임시조치·삭제), 발신자 차단(성공처럼 보이고 저장하지 않음. 발신 제한·봇 확인·필터는 다른 발신자와 똑같이 거친다). 수신자는 신고하면서 보낸 사람 차단을 함께 고를 수 있다. 차단은 보낸 사람의 브라우저 쿠키(`ml_sid`) 기준이라 다른 앱·브라우저에서 보내면 걸리지 않고, 화면·약관도 그만큼만 약속한다.
- 공개된 편지 신고는 로그인한 회원만 한다(하루 10건, `ML_RL_MEMBER_REPORT_DAILY`). 신고만으로 공개가 자동으로 내려가지는 않는다. 운영자가 관리 화면에서 확인해 숨김·임시조치·삭제나 기각(공개 유지)을 정한다. 결과 메일은 신고한 회원의 인증된 이메일로만 보낸다.
- 관리자 직접 조치: 편지 삭제(임시조치한 편지 포함), 박스 정지·해제(공개 페이지·보내기 410, 주인은 수신함을 그대로 본다), 보낸 사람을 모든 박스에서 1년 막기(브라우저 구분값 해시 기준). 관리 화면에서 박스 주소나 편지 주소로 찾고, 조치는 event_log 의 ADMIN_ACTION 으로 남는다. 복원은 조치 전에 숨겨져 있던 편지를 숨김으로 돌린다.
- 임시조치한 공개 편지의 주소는 404 대신 451 "권리침해 신고로 임시조치된 편지예요"(기한 포함, 기한이 지나 결정을 기다리는 동안에는 날짜 없이)를 보인다. 결정이 필요한 임시조치(만료 7일 전·만료)는 관리 화면 대시보드에 늘 보이고, 디스코드에는 편지마다 단계별로 한 번만 알린다.
- 가입 화면은 필수 동의(만 14세, 약관, 개인정보 수집·이용)와 고지 표(목적·항목·보유 기간·동의하지 않을 때)를 보여 준다. 로그인 계정의 이메일은 따로 고른 사람만 알림용으로 저장하고, 알림 설정에서 지울 수 있다.
- 보관 기간: 발신 IP 해시·UA 90일, 지운 편지 행 90일, 신고·관리자 발신자 차단 1년, event_log 의 통계용 구분값 90일(행은 1년), 관리자 열람 기록(`admin.log`) 1년. 회원과 익명 발신자는 통계·접속 기록의 같은 줄에 남기지 않는다. 봉인된 박스의 '열리면 알림' 신청은 봉인이 풀린 뒤 7일까지 둔다. 정리는 매일 05:30 잡이 한다(정리마다 짧은 트랜잭션, event_log 는 5,000행씩). 편지·박스를 지우거나 탈퇴하면 카드 이미지 파일도 바로 지우고, 탈퇴하면 다른 기기의 로그인 세션도 끝낸다. 탈퇴하면 그 회원의 알림 기록에서 받는 주소와 내용을 지우고, 카카오 계정 연결을 끊는다(실패하면 어드민 키로 최대 7일 다시 시도). 카카오 알림을 해제하면 talk_message 동의를 철회한다.
- 운영 경보(디스코드, 운영 필수): 신고 접수, 12시간 넘게 처리하지 않은 신고, Redis·DB 연결 장애(10분 안에 실패한 초가 5개 이상)와 복구, 배치 잡 실패, 백업 실패.
- 관리 화면(/admin)과 관리 API(/api/admin)는 Tailscale 대역과 로컬에서만 열린다. 터널로 들어온 요청은 404로 숨긴다. 운영에서는 SSH 터널로 연 `http://localhost:8083`에서 로그인한다("관리 화면 접속").
- 화면은 어두운 테마 하나다(바탕 #232931, 면 #393E46, 강조 #4ECCA3, 글자 #EEEEEE). 공유 카드는 편지가 잠금화면 구도(썸네일 대표색 바탕), 박스가 밤하늘 구도다. 카드의 일본어·중국어는 대체 글꼴(Pretendard JP, Noto Sans SC)로 그린다.
- 수신함과 공개 목록은 편지 타일 격자(썸네일·노래·가수·보낸 사람)이고, 누르면 화면 가운데 모달에서 재생·편지·공개·신고를 다룬다.
- 화면은 `frontend/`의 React 앱(Vite·TypeScript·react-router)이고, 서버는 JSON API(`/api/**`)와 뼈대 HTML(링크 미리보기용 OG 메타·오류 상태)을 낸다.

## 기술

서버: Java 21, Spring Boot 4.2 (MVC, Security, Session/Redis, Data JPA, Flyway, Mail, Actuator), MySQL 8.4, Redis 7.4, Gradle 9.9.
화면: React 19, TypeScript 7, Vite 8(Rolldown·Lightning CSS), react-router 7, lucide-react(`frontend/`). Node 22 이상과 npm이 필요하다.
테스트는 JUnit 6, Testcontainers(MySQL·Redis), GreenMail, MockRestServiceServer를 쓴다.
운영: Docker 컨테이너(앱 이미지 `Dockerfile`, 스택 `deploy/docker/compose.yml`: 앱 블루·그린, nginx 1.27, MySQL 8.4, Redis 7.4), 이미지 저장소 GHCR, 서버 구성 Ansible, 관측 Grafana Alloy. 운영 MySQL·Redis 도 테스트와 같은 판이다.

서버와 화면이 나뉘는 방식:

| 요청 | 처리 |
|---|---|
| `/`, `/b/{slug}`, `/me/**`, `/admin/**` 같은 화면 주소 | `ShellController`가 빌드된 `index.html`에 제목·OG 메타·오류 상태를 끼워 낸다. React 가 떠서 `/api/**`로 자료를 받는다 |
| `/api/**` | JSON. 바꾸는 요청은 `/api/session`에서 받은 CSRF 토큰을 `X-XSRF-TOKEN` 헤더로 보낸다. 로그인이 필요하면 401 |
| `/oauth2/**`, `/logout`, `/me/settings/kakao/*`, `/me/verify-email` | 서버가 그대로 처리하고 화면으로 돌려보낸다 |
| `/cards/**`, `/me/letters/{id}/*.png` | 카드 이미지 |

## 로컬 실행

준비물은 JDK 21, Node 22 이상(npm 포함), Docker Desktop이다. 외부 키는 없어도 된다.

```bash
docker compose up -d
```

```bash
./gradlew bootRun
```

`bootRun`과 `build`는 먼저 `frontend/`를 `npm ci` + `npm run build`로 빌드해(`build/frontend`) 서버가 그 결과를 낸다. 화면만 고치면서 바로 보려면 서버를 띄운 채 다른 터미널에서:

```bash
cd frontend && npm run dev
```

http://localhost:5173 이 Vite 개발 서버이고 `/api` 등은 8083 으로 넘긴다. 빌드 결과로 확인하려면 `cd frontend && npm run build` 뒤 새로고침한다(로컬 프로필은 `build/frontend`를 바로 읽는다).

- 서비스: http://localhost:8083
- 로그인: http://localhost:8083/dev/login (개발용 로그인, local 프로필에서만 켜진다)
- 관리 화면: 개발용 로그인의 "관리자(kakao:dev-admin)로 로그인" 뒤 http://localhost:8083/admin
- 메일함(Mailpit): http://localhost:8025
- 키가 없을 때의 대체: 유튜브는 가짜 카탈로그(실제 공개 영상 ID + 샘플 제목, 임베드 불가·연령 제한·라이브 예시 포함), 카카오는 가짜 연결(서버 로그에 메시지가 찍힌다), 디스코드는 로그.
- 포트: MySQL 3307, Redis 6380, Mailpit 1025/8025, 앱 8083, Actuator 9083(127.0.0.1).

## 테스트

```bash
./gradlew test
```

```bash
./gradlew integrationTest
```

```bash
./gradlew build
```

- `test`: 도메인 규칙, 필터, 암호화, URL 파서, 카드 렌더러, 외부 API 어댑터(가짜 HTTP 서버), 설정 검사, 유튜브 정책 점검(`frontend/src` 정적 검사), 배포 파일 점검(`DeployFilesTest`: 배포·백업 스크립트 순서, 워크플로, 줄 끝. `DockerFilesTest`: `Dockerfile`·`compose.yml`·nginx 설정·`deploy.sh`·docker 프로필·Ansible 변수의 서브넷·주소·포트가 같은지, 게시 포트가 127.0.0.1 뿐인지, 힙과 실측 힙 밖 메모리가 컨테이너 상한 안인지, 정지 대기 시간, 비밀값이 없는지), 긴급 정지 동작. Docker가 필요 없다.
- `integrationTest`(Docker 필요): 실제 MySQL·Redis 컨테이너로 보내기 흐름(순번 동시성·발신과 공개가 겹칠 때의 편지 수·멱등·발신 제한·차단·받기 멈춤), 알림 아웃박스(GreenMail·가짜 카카오, 박스별 묶음), 봉인·보관·스냅샷 갱신·지표·탈퇴, 관리자 조치(삭제·정지·발신자 차단·임시조치 안내), 뼈대 HTML 과 JSON API(MockMvc), 내장 서버(프록시 헤더·쿠키·오류 화면·정적 캐시), 컨테이너 앞단(`DockerFrontIntegrationTest`: ml-nginx·게이트웨이를 거친 관리 터널과 이용자 IP)을 확인한다.
- 화면의 타입 검사는 `npm run build`(tsc) 가 한다. 화면 자체를 돌리는 자동 테스트는 없다.
- `build`는 둘 다 돌리고 `build/libs/musicletter.jar`를 만든다. 카드 견본 이미지는 `build/card-samples/`에 남는다.
- 운영 스택·전환·배포 스크립트는 Gradle 밖의 bash 시험으로 본다("배포").

## 코드 구조

| 패키지 | 내용 |
|---|---|
| `domain` | 엔티티(회원·박스·편지·신고·아웃박스 등), 상태 전이, 메시지 필터, 봉인 규칙, ID 생성 |
| `app` | 서비스: 박스·수신함·보내기·알림·신고·카드·계정·운영 잡(봉인·아웃박스·보관·지표·요약) |
| `infra` | 외부 연결: YouTube·카카오·메일·디스코드 어댑터와 가짜 구현, Redis 카운터·제한, 암호화, 카드 렌더러, 저장소 |
| `web` | 화면·API 컨트롤러, 인증(OAuth·가입 확인), 보안 헤더·관리 화면 접근·접속 로그 필터 |
| `config` | 설정 값(`ml.*`), 보안·세션 쿠키·예약 잡·운영 기동 검사 |

DB 스키마는 `src/main/resources/db/migration/` 의 V1~V9 이다. V1 은 처음 스키마이고, 새 마이그레이션은 이전 판이 그대로 돌 수 있게(하위 호환으로) 다음 번호로 쓴다(V5: 박스·편지 낙관적 잠금 버전, 받기 멈춤·정지·알림 묶음 칸, `sender_ban`, `event_log(created_at)` 인덱스, V6: 신고 검토 중 표시 `letter.review_hold_at`, V7: 카카오 연결 끊기 재시도 `kakao_unlink_retry`, V8: 공개 목록 인덱스 `ix_letter_box_status_published`, V9: 자동 공개 중지를 없애며 쓰지 않게 된 V6 의 `review_hold_at` 삭제. 칸을 쓰지 않는 판을 먼저 배포한 뒤 다음 배포에 넣었다). 규칙과 실패했을 때의 복구는 아래 "DB 변경과 복구"에 있다.
편지 상태를 바꾸는 코드는 박스 행 → 편지 행 순서로 잠그고(`LetterLocks`), 공개 곡 수는 원자적 UPDATE 로만 바꾼다. 보내기가 `uk_letter_box_seq` 에 걸리면 letter_count 를 가장 큰 순번에 맞추고 한 번 다시 저장한다(디스코드 경고).

## 설정

운영 값은 모두 환경 변수(`ML_*`)로 넣는다. 목록과 설명은 `deploy/musicletter.env.example`에 있다.
운영 프로필(`prod`)은 필수 값이 비어 있거나 `dev-only` 값이면 기동을 멈추고 무엇이 빠졌는지 출력한다.

운영에서는 앱 컨테이너가 `prod,docker` 프로필로 돌고, compose 가 서버의 `/etc/musicletter.env`를 env_file 로 읽는다. DB·Redis 주소(`ML_DB_URL`·`ML_REDIS_HOST`·`ML_REDIS_PORT`)와 슬롯 포트는 `compose.yml`이 컨테이너 값으로 덮는다.
env 는 컨테이너를 만들 때만 읽는다. `docker restart`나 `docker compose restart`로는 바뀐 값이 들어가지 않는다. 값을 바꾼 뒤에는 같은 판을 다시 배포한다. 서버에 이미 있는 이미지로 바로 하려면 `sudo /opt/musicletter/deploy.sh "$(sudo cut -d: -f2 /opt/musicletter/releases/CURRENT)"`(1분쯤, 쉬는 슬롯이 새 env 로 떠서 넘겨받으므로 끊기지 않는다). Actions 의 Deploy 를 같은 커밋으로 다시 돌려도 된다.

`ML_MAIL_MODE`는 메일 발송 방식이다: `smtp`(기본, Gmail 로 실제로 보낸다), `log`(개발·시험용. 보내지 않고 제목만 로그에 남기며 화면에는 보인다), `disabled`(이메일 기능을 화면에서 모두 숨기고 API 는 거부한다. `ML_MAIL_USER`·`ML_MAIL_APP_PASSWORD`·`ML_MAIL_FROM`이 비어도 운영이 뜬다). 이미 도는 서버에서 바꾸려면 `/etc/musicletter.env`에 `ML_MAIL_MODE=disabled`를 직접 넣고 같은 판을 다시 띄운다: `sudo /opt/musicletter/deploy.sh "$(sudo cut -d: -f2 /opt/musicletter/releases/CURRENT)"`. 다시 켤 때는 Gmail 값을 채우고 그 줄을 지운 뒤 같은 명령이다. 끄기 전에 쌓인 메일(대기·요약 대기)은 워커와 저녁 요약 잡이 `mail disabled`로 취소한다(배포로 두 슬롯이 함께 도는 동안 다른 슬롯이 보낼 수 있게 2분이 안 된 행은 미룬다. 관리 화면 알림 목록에서 사유로 보인다). 꺼 둔 동안 남은 자료는 05:30 보관 정리 잡(`RetentionService`)이 지운다: 취소한 EMAIL 아웃박스 행은 30일, 이메일 인증 요청은 만료 뒤 7일, 발신자의 "열면 알림" 신청은 90일(봉인 박스는 열린 뒤 7일까지).

## 외부 서비스 연결 체크리스트

키·계정 등록은 본인이 직접 하고, 값은 서버의 `/etc/musicletter.env`에만 넣는다(이 저장소에 넣지 않는다).

1. **도메인**: 구매 뒤 Cloudflare에 연결한다. 정해지면 아래 콜백 주소의 `<도메인>`을 채운다.
2. **YouTube Data API v3**: Google Cloud 프로젝트에서 API를 켜고 API 키를 만든다. 키는 "YouTube Data API v3"만 쓰도록 제한한다. 서비스가 열리면 쿼터 확장 신청서(서비스 주소·개인정보처리방침 주소 필요)를 낸다. 신청서에는 공유 카드의 썸네일 사용 범위를 함께 적는다. 승인 전에는 하루 검색 95회·유닛 9,000으로 스스로 막는다(`ML_YT_SEARCH_DAILY_LIMIT`, `ML_YT_UNITS_DAILY_LIMIT`). 2026-12-18 에 search.list 하루 2,100회가 6개월 동안 승인되어, 운영은 검색 2,000회·IP당 50회로 올렸다(유닛 9,000 은 그대로). 기간이 끝나기 전에 다시 신청할지 정한다. 유닛이 떨어지면 링크 확인도 막고 직접 적기로 안내한다(oEmbed 같은 문서에 없는 경로로 대신 확인하지 않는다). 신청 전에 고칠 것과 신청 문안은 로컬 `문서/참고/쿼터_신청_카드_설명.md`.
3. **카카오**: 카카오 디벨로퍼스 앱 → 카카오 로그인 켜기, Client Secret 켜기. Redirect URI 두 개 `https://<도메인>/login/oauth2/code/kakao`, `https://<도메인>/me/settings/kakao/callback`. 동의 항목은 이메일(선택)과 카카오톡 메시지 전송(talk_message)이다. talk_message는 비즈 앱 전환이 필요하다. [앱] → [플랫폼] → Web의 사이트 도메인에 `https://<도메인>`을 등록한다(카카오톡 알림의 링크 버튼은 등록한 도메인만 열린다). 비즈 앱 전환이나 talk_message 승인이 늦으면 `ML_KAKAO_MODE=disabled`로 로그인은 켜 두고 알림 연결만 숨긴다. 앱 키 화면의 어드민 키는 서버 `/etc/musicletter.env`의 `ML_KAKAO_ADMIN_KEY`에만 넣는다(저장소·예시 파일·에이전트 세션에는 넣지 않는다). 알림 토큰이 없는 카카오 회원이 탈퇴할 때 연결 끊기(`/v1/user/unlink`)에 쓴다. 비어 있으면 운영 기동 때 경고가 남고, 그런 회원의 연결 끊기는 재시도 대상으로 최대 7일 남았다가 지워진다.
4. **Google**: OAuth 동의 화면(외부, openid·email 범위)과 웹 클라이언트. 리디렉션 URI `https://<도메인>/login/oauth2/code/google`.
5. **네이버**: 애플리케이션 등록(콜백 `https://<도메인>/login/oauth2/code/naver`) 뒤 검수를 신청한다. 검수 전까지는 키를 비워 두면 버튼이 숨는다.
6. **Gmail**: 보내는 계정에 2단계 인증을 켜고 앱 비밀번호를 만든다(`ML_MAIL_USER`, `ML_MAIL_APP_PASSWORD`). 개인 계정 대신 알림 발송 전용 계정을 권한다. 보내는 사람 이름은 `ML_MAIL_FROM="Music Letter <그 계정 주소>"`로 정하고, 답장은 `ML_CONTACT_EMAIL`로 간다(앱이 Reply-To를 붙인다). 최근 24시간 450통(Gmail 처럼 날짜가 아니라 지난 24시간으로 센다)에서 스스로 멈춘다. 새 편지 알림·저녁 요약은 그중 400통까지만 쓰고 넘으면 저녁 요약으로 묶으며, 남은 50통은 인증·발신자 알림·신고 결과 메일 몫이다. 이 메일들은 예산이 차도 실패로 끝나지 않고 정각마다 다시 시도한다(인증 메일은 링크가 만료되면 취소). 인증 메일은 회원당·받는 주소당·IP당 하루 5·3·10통까지다. 발신자의 "열면 알림" 신청은 주소를 인증하지 않으므로(남의 주소로 신청해 자기 박스를 열면 그 주소로 메일이 간다) 받는 주소당 하루 5번, IP당 하루 30번까지 받는다(`SenderNotifyService`). 같은 편지에 다시 누른 것은 세지 않는다. 구글 계정 비밀번호를 바꾸면 앱 비밀번호가 모두 폐기되므로 새로 만들어 넣는다(로그인이 거절되면 디스코드로 바로 알린다). 계정을 아직 못 쓰면 `ML_MAIL_MODE=disabled`로 띄운다("설정"). 이메일 기능이 화면에서 숨고 이 항목의 값이 비어도 기동한다.
7. **운영 연락처**: 신고·문의 전용 이메일(`ML_CONTACT_EMAIL`)과 개인정보처리방침에 적을 보호책임자 성명(`ML_OPERATOR_NAME`). 성명이 비었거나 예시의 자리표시·기본값이면 운영 기동이 멈춘다. 문의 이메일이 주소 하나의 형식이 아니거나 `ML_MAIL_FROM`에 예시 주소(`발송계정@gmail.com`)가 남아 있어도 멈춘다(smtp 일 때만).
8. **디스코드 웹훅**(`ML_DISCORD_WEBHOOK_URL`, 필수): 운영 경보를 받는다(위 '기능'의 운영 경보). 비었거나 `https://`로 시작하지 않으면 운영 기동이 멈춘다. 서버가 통째로 꺼지면 앱이 보내는 알림도 오지 않는다(외부 업타임 점검은 정하지 않았다). **GA4 측정 ID**·**후원 링크**는 선택이다.
9. **비밀 키 3개**: 서버에서 `openssl rand -base64 48`로 만든다(`ML_CRYPTO_KEY`, `ML_HASH_PEPPER`, `ML_SENDER_COOKIE_KEY`). 페퍼를 바꾸면 차단·제한 기록이 끊기므로 유출 때만 바꾼다.
10. **관리자 지정**: 운영에서 한 번 로그인한 뒤 `제공자:식별번호`(예: `kakao:1234567890`)를 `ML_ADMIN_PROVIDER_IDS`에 넣고 같은 판을 다시 배포한다("설정"). 값은 서버에서 `sudo /opt/musicletter/ml-sql.sh -e "SELECT CONCAT(LOWER(provider), ':', provider_user_id) AS admin_id, created_at FROM member ORDER BY id DESC LIMIT 5"`로 찾는다. 관리자 권한은 로그인할 때 붙으므로 배포 뒤 아래 "관리 화면 접속"으로 다시 로그인한다.
11. **로그인 버튼 모양**: 카카오(컨테이너 #FEE500, 말풍선 심볼, 레이블 #000 85%, 모서리 12px, 문구 "카카오 로그인")·네이버(#03C75A, 흰 N 심볼, "네이버 로그인")·Google(어두운 테마 #131314·테두리 #8E918F, 표준색 G, "Google 계정으로 로그인")의 가이드에 맞춰 두었다(`Login.tsx`·`styles.css`의 `.sso`). 색·심볼·문구는 가이드가 정한 것이라 바꾸지 않고, 세 버튼은 같은 크기로 둔다. 네이버 검수가 버튼도 본다.
12. **관리자 로그인 콜백**: 관리자로 쓸 계정의 제공자 콘솔에 `http://localhost:8083/login/oauth2/code/<kakao|google|naver>`를 3~5번의 공개 도메인 콜백과 함께 추가로 등록한다. 관리 화면은 SSH 터널의 localhost에서만 로그인되고, 이 주소가 등록돼 있지 않으면 제공자가 로그인을 거절한다.
13. **Turnstile(봇 확인)**: Cloudflare 대시보드 → Turnstile에서 위젯을 만든다(호스트 이름은 서비스 도메인, 모드 Managed). 사이트 키·비밀 키를 `ML_TURNSTILE_SITE_KEY`·`ML_TURNSTILE_SECRET_KEY`에 넣는다. 비워 두면 봇 확인 없이 돌고 기동 로그에 경고만 남는다. 켜기 전에 카카오톡(안드로이드·iOS)·인스타그램 앱 안 브라우저에서 처음 보내기를 해 위젯이 뜨고 → 저절로 다시 보내지고 → 완료 화면이 나오는지, 같은 브라우저의 두 번째 보내기는 묻지 않는지, 실패하면 '브라우저로 열기' 안내가 나오는지 본다. 문제가 있으면 키를 비우고 같은 판을 다시 배포한다("설정"). 로컬 시험은 Cloudflare 공개 시험 키(`application-local.yml` 주석)로 한다.
14. **방문 통계(GA4, 선택)**: Google Analytics 에서 속성과 웹 데이터 스트림(`https://<도메인>`)을 만들고 측정 ID(`G-`로 시작)를 `ML_GA_MEASUREMENT_ID`에 넣는다. 화면은 이용자가 화면 아래 안내에서 동의한 브라우저에서만 GA 를 불러오고(동의는 처리방침 판과 함께 브라우저에 저장, 판이 바뀌면 다시 묻는다), 바닥의 "방문 통계 설정"으로 철회하면 GA 쿠키를 지운다. 관리 화면과 localhost 에서는 불러오지 않는다. 페이지뷰는 박스·편지·토큰·박스 번호를 지운 주소(`/b/:slug` 등)로 직접 보내므로 GA 에서 다음을 맞춘다: 데이터 스트림의 향상된 측정은 끈다(켜 두면 브라우저 기록 이벤트로 실제 주소가 그대로 간다). 관리 → 데이터 설정 → 데이터 보관은 2개월(처리방침·동의 안내에 2개월로 적었다). Google 신호 데이터 수집과 광고 개인 최적화는 켜지 않는다. 바꾸면 처리방침과 동의 안내(`frontend/src/components/AnalyticsConsent.tsx`)를 함께 고친다. 정적 검사는 `AnalyticsConsentChecklistTest`.

## 서버 준비(홈서버)

서버 구성은 코드다(`deploy/ansible/`). 이 PC 에서 Tailscale SSH 로 플레이북을 돌리면 README 에 손으로 적혀 있던 설치 절차가 그대로 적용되고, 두 번째 실행은 바뀌는 것이 없어야 한다(멱등). 서버를 새로 깔거나 `deploy/`의 스크립트·compose·nginx·Alloy 설정이 바뀐 판을 올릴 때도 같은 명령이다.

운영은 컨테이너 스택이다(`deploy/docker/compose.yml` → 서버의 `/opt/musicletter/docker/compose.yml`, 프로젝트 이름 `musicletter`).

```
cloudflared(호스트) ─┐
SSH 터널(관리) ──────┴→ 127.0.0.1:8080 → ml-nginx 172.31.240.10
                                          └→ ml-app-blue .21:8083(관리 9083) / ml-app-green .22:8084(관리 9084)
                                               ├→ ml-mysql .11:3306 (8.4, 볼륨 ml-mysql-data)
                                               └→ ml-redis .12:6379 (7.4, ACL·AOF, 볼륨 ml-redis-data)
```

- 브리지 네트워크 `ml`(172.31.240.0/24, 게이트웨이 172.31.240.1)에 주소를 고정한다. 업스트림 파일에 이름 대신 IP 를 써서 재부팅 순서와 상관없이 nginx 가 뜬다. 서브넷·주소·포트는 `compose.yml`·`deploy.sh`·`application-docker.yml`·`group_vars/all/main.yml`에 같은 값으로 있고 `DockerFilesTest`가 맞춰 본다.
- 호스트에 게시하는 포트(8080, 8083·8084, 9083·9084)는 모두 127.0.0.1 에만 연다. Docker 가 연 포트는 UFW 를 우회하므로 0.0.0.0 으로 열면 바로 바깥에 열린다. MySQL·Redis 는 게시하지 않는다.
- 호스트에서 들어온 요청(cloudflared, SSH 터널)은 컨테이너 안에서 게이트웨이에서 온 것으로 보인다. docker 프로필이 서브넷을 신뢰 프록시로 두고 `ML_ADMIN_CIDRS` 뒤에 `172.31.240.1/32`를 붙인다. 공개 요청은 cloudflared 가 넣은 이용자 IP 로, 관리 터널은 관리 허용 대역(게이트웨이)으로 판단한다("관리 화면 접속").
- 앱 컨테이너는 호스트 `musicletter`의 uid·gid(`/opt/musicletter/docker/.env`의 `ML_UID`·`ML_GID`)로 돌고 `/var/log/musicletter`·`/var/lib/musicletter`를 그대로 붙인다. 로그·금칙어 파일의 권한과 Alloy 의 파일 수집은 이 호스트 폴더를 그대로 쓴다.
- MySQL·Redis 는 Music Letter 전용이다. 호스트의 MySQL 8.0·Redis 7.0 은 marketprice 가 계속 쓰므로 건드리지 않는다. ml-mysql 의 root 비밀번호는 `/etc/musicletter/mysql.env`, ml-redis 운영 사용자 `ml-ops`의 비밀번호는 `/etc/musicletter/redis.env`의 `REDISCLI_AUTH`다. 둘 다 플레이북이 서버에서 한 번 만들고 다시 덮어쓰지 않는다(root 600). Redis 의 `default` 사용자는 꺼져 있고, 앱 사용자 `musicletter`는 `ml:*` 키만 쓴다. `redis.conf`는 플레이북이 vault 값으로 만든다(`/opt/musicletter/docker/redis/`, 폴더 root 700).
- DB 는 `sudo /opt/musicletter/ml-sql.sh`로 연다(대화형. 한 문장은 `-e "<SQL>"`, 덤프 적재는 `... | sudo /opt/musicletter/ml-sql.sh`). 예전의 `sudo mysql musicletter` 자리다. Redis 는 `sudo docker exec -it ml-redis redis-cli --user ml-ops --no-auth-warning`.
- 배포 사용자는 docker 그룹에 넣지 않는다(docker 그룹은 root 와 같다). sudoers 는 `deploy.sh` 하나만 허용하고, 서버에 레지스트리 토큰을 두지 않는다("배포"). 손으로 컨테이너를 볼 때는 본인 계정으로 `sudo docker ...`.

플레이북이 하는 일(역할별):

- `common`: 서비스 계정 `musicletter`·배포 사용자(공개 키), `/opt/musicletter`·`incoming`·`/var/lib/musicletter`·`/var/log/musicletter`·`/etc/musicletter` 디렉터리와 권한, `deploy.sh`·`backup.sh`·`ml-sql.sh`(root 755), sudoers(`visudo -cf` 검사), `/etc/musicletter.env`의 DB·Redis 비밀번호(vault 값), 이 PC 에 검토한 금칙어 초안이 있으면 복사.
- `docker`: Docker 공식 apt 저장소(키 지문 확인)에서 엔진과 compose 플러그인, `/etc/docker/daemon.json`(json-file 로그 10MB×3, `live-restore`).
- `stack`: `/opt/musicletter/docker`(compose·nginx 설정·`.env`·`redis.conf`), 업스트림 파일 첫 값(`/opt/musicletter/nginx-upstream/upstream.conf`, 없을 때만 `server 172.31.240.21:8083;`), 위 비밀값 파일 두 개, ml-mysql·ml-redis 기동(healthy 까지), 앱 DB 와 사용자 `'musicletter'@'172.31.240.%'`(없을 때만), 호스트에 nginx 패키지가 남아 있으면 멈추고 끈 뒤 ml-nginx 기동. 앱 슬롯 컨테이너는 다루지 않는다(`deploy.sh`만 띄우고 끈다).
- `cloudflared`: `config.yml` ingress 맨 위의 Music Letter 블록(`http://localhost:8080`, `cloudflared tunnel ingress validate` 뒤 재시작). `backup`: age·rclone, `/var/backups/musicletter`, root crontab(`30 3 * * *`). `observability`: Grafana Alloy(apt 키 지문 확인 → 저장소 → 패키지 → 설정 문법 검사 → `secrets.env` 드롭인 → `musicletter`·`systemd-journal` 그룹 → 서비스).
- 세 env 파일(`/etc/musicletter.env`, `/etc/musicletter-backup.env`, `/etc/alloy/secrets.env`)은 **없을 때만 예시를 복사**하고 값은 건드리지 않는다.

1. 이 PC 준비: Windows 에서 Ansible 은 WSL 이나 Docker 안에서만 돈다. Docker Desktop 이 있으면 `deploy/ansible/run.ps1` 이 Ansible 컨테이너(이미지 `ml-ansible-ctl`, 같은 폴더의 `Dockerfile`·`requirements.yml` 로 만든다)에서 플레이북을 돌린다. 인자는 `ansible-playbook` 그대로이고(`.\deploy\ansible\run.ps1 site.yml --check --diff --ask-vault-pass -K`), vault·sudo 비밀번호는 컨테이너 안에서 묻는다. 관리 키 `~/.ssh/musicletter_admin` 과 `known_hosts` 는 읽기 전용으로 붙여 컨테이너 안에 600 으로 복사하고(inventory 의 `ansible_ssh_private_key_file: /root/.ssh/musicletter_admin`), 붙인 폴더가 누구나 쓸 수 있는 것으로 보여 Ansible 이 `ansible.cfg` 를 무시하므로 `ANSIBLE_CONFIG` 를 직접 준다. 컨테이너에서 서버의 Tailscale 주소로 SSH 가 닿고 `--syntax-check`·`--list-hosts` 가 도는 것을 확인했다(2026-11-08). WSL·Linux 에서는 `pipx install ansible` 뒤 `cd deploy/ansible && ansible-galaxy collection install -r requirements.yml`.
2. 인벤토리: `cp inventory.example.yml inventory.yml` 뒤 서버의 Tailscale IP(또는 MagicDNS 이름)와 sudo 가 되는 본인 계정을 넣는다. 이 파일은 저장소에 올라가지 않는다.
3. 비밀값: `cp vault.example.yml group_vars/all/vault.yml` → DB·Redis 비밀번호를 채운다(`openssl rand -base64 24`) → `ansible-vault encrypt group_vars/all/vault.yml`. 이 값이 ml-mysql·ml-redis 의 앱 사용자 `musicletter` 비밀번호가 되고, 플레이북이 같은 값을 `/etc/musicletter.env`의 `ML_DB_PASSWORD`·`ML_REDIS_PASSWORD`에 넣는다(vault 가 원본, 나머지 값은 본인이 채운다). ml-mysql 사용자 비밀번호는 처음 만들 때만 들어가므로 나중에 바꾸려면 `ml-sql.sh`로 `ALTER USER`도 한다. 고칠 때는 `ansible-vault edit`.
4. `group_vars/all/main.yml`에서 `ml_domain`(서비스 도메인), `ml_deploy_user`(GitHub Variables 의 `DEPLOY_USER`와 같게), `ml_deploy_pubkey`(배포 키의 공개 키 한 줄)를 채운다.
5. 실행(두 번째 실행은 `changed=0` 이어야 한다. 한 영역만: `--tags stack` 등 `common docker stack cloudflared backup observability`):

   ```bash
   ansible-playbook site.yml --ask-vault-pass -K
   ```

   Windows 에서는 저장소 루트에서 `.\deploy\ansible\run.ps1 site.yml --ask-vault-pass -K`(먼저 `--check --diff` 로 바뀔 것만 본다).

6. 서버에서 세 env 파일을 채운다: `/etc/musicletter.env`(연결 체크리스트의 값. `ML_DB_URL`·`ML_REDIS_HOST`·`ML_REDIS_PORT`는 compose 가 덮으므로 예시 그대로 둔다. `ML_REDIS_DB`는 기본 2이고, 전환하는 서버는 지금 값을 바꾸지 않는다), `/etc/musicletter-backup.env`, `/etc/alloy/secrets.env`("관측과 경보"). 채운 뒤 `sudo systemctl restart alloy`. 앱은 첫 배포 때 뜬다.
7. 첫 배포는 Actions `Deploy`를 수동 실행하거나 main 에 머지한다. 배포가 끝나면 "배포 뒤 확인". `sudo docker ps`에 ml-nginx·ml-mysql·ml-redis·ml-app-blue 가 보인다.

플레이북이 하지 않는 것(본인이 한다):

- Tailscale: 관리 콘솔 Machines에서 이 서버 노드의 메뉴 → Disable key expiry를 켠다. 켜지 않으면 노드 키가 만료돼(기본 180일) Actions 배포(`deploy.yml`)와 Tailscale 관리 접속이 함께 끊긴다. 서비스는 터널로 계속 떠 있어서 늦게 알게 된다.
- Cloudflare: Caching → Configuration → **Browser Cache TTL** 을 **Respect Existing Headers** 로 둔다. 다른 값이면 Cloudflare 가 카드의 짧은 캐시(편지 1분)를 그 값으로 늘려 브라우저로 보내, 공개를 멈춘 카드가 브라우저에 오래 남는다. 확인: `curl -sI https://<도메인>/cards/site.png | grep -i cache-control` 이 `max-age=600`. 서브도메인 CNAME(터널) 연결, SSL/TLS → Edge Certificates → **Always Use HTTPS**. 쿠키(`ML_XSRF`·`ml_sid`)가 Secure 라서 `http://`로 들어온 사람은 보내기가 403(CSRF)으로 실패한다(앱은 http를 https로 돌리지 않는다). cloudflared 는 `127.0.0.1:8080`(ml-nginx)으로 보낸다. `compose.yml`의 `ports:`를 고칠 때 `127.0.0.1:`을 빼지 않는다(위의 UFW 우회).
- 백업 키와 Google Drive: 덤프를 `/var/backups/musicletter`에 7일 두고, 운영 금칙어 파일과 함께 age로 암호화해 Google Drive에 올린다(30일 보관, 휴지통을 거치지 않고 지운다). 덤프는 `docker exec ml-mysql`의 `mysqldump`로 뜬다(root 비밀번호는 컨테이너 환경에서 `MYSQL_PWD`로 넘겨 명령줄에 남지 않는다). 배포 직전에는 `deploy.sh`가 `backup.sh pre-deploy`로 한 번 더 뜬다(`ml-pre-deploy-<날짜>-<시각>.sql.gz`, 로컬만, 7일). 실패하면 디스코드로 알리고, 기록은 `journalctl -t musicletter-backup`에 남는다. Redis 는 세션·카운터뿐이라 백업하지 않는다(ml-redis 는 AOF 로 재시작을 견딘다).
  1. 암호화 키: 서버가 아니라 이 PC에서 `age-keygen -o musicletter-backup.key`. 출력된 공개키(`age1...`)만 서버에 넣는다. 개인키 파일 내용은 비밀번호 관리자에 넣고 PC의 파일은 지운다. 이 키가 없으면 백업을 열 수 없다.
  2. Google Drive 연결은 본인 터미널에서: `sudo rclone config` → n(새 리모트) → 이름 `gdrive` → Google Drive → scope는 `drive.file`(rclone이 만든 파일만 접근). 서버에 브라우저가 없으면 "Use auto config? n"을 고르고, 브라우저가 있는 PC에서 `rclone authorize "drive"`로 받은 토큰을 붙여 넣는다. 확인은 `sudo rclone lsd gdrive:`.
  3. `/etc/musicletter-backup.env`에 `ML_BACKUP_AGE_RECIPIENT`(공개키)와 `ML_BACKUP_RCLONE_DEST`(예: `gdrive:musicletter-backup`)를 채운다. `ML_BACKUP_PING_URL`은 선택이다. healthchecks.io 같은 서비스에 하루 주기·여유 1시간으로 체크를 만들고 그 핑 주소를 넣으면, 백업 성공 핑이 끊길 때 그 서비스가 알린다.
  4. 한 번 손으로 돌려 본다: `sudo /opt/musicletter/backup.sh && sudo rclone ls gdrive:musicletter-backup`.
  5. `/etc/musicletter.env`의 값(특히 `ML_CRYPTO_KEY`·`ML_HASH_PEPPER`·`ML_SENDER_COOKIE_KEY`)도 비밀번호 관리자에 따로 둔다. 백업에는 들어 있지 않고, 잃으면 카카오 토큰을 풀 수 없으며 차단·제한 기록이 끊긴다.
- Redis 계정: 세션(`ml:sess:*`)은 JDK 직렬화라, 같은 Redis 에 쓸 수 있는 프로세스는 관리자 세션을 만들 수 있다. ml-redis 는 Music Letter 전용이고 `default`가 꺼져 있어 `musicletter`·`ml-ops` 비밀번호를 가진 쪽만 쓴다. 다른 서비스에 ml-redis 를 나눠 주지 않는다. `ML_REDIS_PASSWORD`가 비면 운영 기동 때 경고 로그를 남긴다(비밀번호가 없으면 사용자 이름도 쓰이지 않는다).
- 금칙어 운영 목록(선택): `deploy/banned-words.example.txt` 참고, `/var/lib/musicletter/banned-words.txt`. 이 파일은 기본 목록에 더해지고 `-단어` 줄만 기본 목록에서 뺀다. 빼서 기본 목록보다 적어지면 기동 경고와 디스코드 알림이 간다. 관리 화면 대시보드에서 개수와 출처를 확인한다. 비교는 공백·숫자·기호를 지우고 전각·반각 문자를 접은 소문자로 하는 부분 일치다. 평범한 말이 막히면("6시 발매" → "시발") 운영 파일에서 빼지 말고 코드의 오탐 예외(`MessagePolicy.FALSE_POSITIVES`)에 더한다. 직접 적은 노래 제목·가수 칸은 영문 금칙어를 보지 않는다. 이 PC 의 `deploy/banned-words.draft.txt`(검토한 초안, git에 올리지 않음)는 플레이북이 서버에 없을 때만 복사한다. 바꾼 뒤에는 관리 화면에서 금칙어를 다시 읽는다.
- 메모리: 첫 배포 뒤 아래 "JVM 메모리 확인"으로 한 번 잰다.

### JVM 메모리 확인

이미지(`Dockerfile`)의 JVM 옵션: 힙 `-Xmx512m`, 메타스페이스 256MB, 다이렉트 버퍼 64MB. 컨테이너 전체는 compose 의 `mem_limit`이 묶는다: 앱 슬롯마다 `1g`, ml-mysql `768m`(`innodb-buffer-pool-size=256M`), ml-redis `384m`(`maxmemory 256mb`), ml-nginx `128m`. 배포로 슬롯을 바꾸는 1분쯤은 앱 컨테이너 둘이 함께 떠서 앱만 최대 2G, 스택 상한의 합은 약 3.3G 다. `free -m`으로 marketprice 등 다른 서비스를 합쳐도 남는지 본다. 스토리 카드(1080x1920)를 그릴 때와 일본어·중국어 글꼴을 읽을 때 힙 밖 메모리가 늘어나므로 서버에서 실제 값을 본다.
`-XX:+ExitOnOutOfMemoryError`가 있어 힙이 모자라면 프로세스가 끝나고 Docker 가 다시 띄운다(`restart: unless-stopped`, 반쯤 살아 있는 상태로 남지 않는다). `mem_limit`을 넘으면 커널이 컨테이너 프로세스를 죽이고(`sudo docker inspect -f '{{.State.OOMKilled}}' ml-app-<슬롯>`), 그동안 잡 락이 남아 알림이 늦어진다.

로컬 실측(2026-10-06, Windows, JDK 21.0.12, 같은 JVM 옵션, 예약 잡 켬): 기동 직후 NMT committed 465MB(힙 158MB), 일본어·중국어·한국어 제목 편지 40통의 카드 88장을 동시에 그린 뒤 730MB(힙 365MB, 힙 밖 약 365MB), 작업 집합 최대 752MB. 힙이 512MB까지 차면 900MB 안팎이라 예전 상한 768M은 모자라고 `-Xmx448m`로 낮춰도 넘는다. 리눅스 서버에서 아래로 다시 잰다.

1. `/etc/musicletter.env`에 `JAVA_TOOL_OPTIONS=-XX:NativeMemoryTracking=summary -XX:+UnlockDiagnosticVMOptions -XX:+PrintNMTStatistics` 한 줄을 잠시 넣고 같은 판을 다시 배포한다("설정"). 새 슬롯 컨테이너가 이 옵션으로 뜬다.
2. 일본어·중국어 제목 편지를 포함해 서로 다른 편지의 스토리 카드를 몇십 장 저장한다. 그동안 `sudo docker stats --no-stream ml-app-<슬롯>`의 MEM USAGE 가장 큰 값을 본다.
3. 그 슬롯이 끝날 때(다음 배포가 멈춘다) 항목별 사용량이 컨테이너 출력에 남는다: `sudo docker logs ml-app-<슬롯> 2>&1 | grep -A40 'Native Memory Tracking'`. 멈춘 컨테이너의 출력은 그 슬롯이 다음에 다시 만들어질 때까지 남는다.
4. MEM USAGE 가 `mem_limit`의 80%를 넘었으면 `compose.yml`의 앱 `mem_limit`을 올린다. 서버 메모리가 모자라 1G를 줄 수 없으면 `Dockerfile`의 `-Xmx`를 낮추고 카드를 다시 저장해 본다(둘 다 `DockerFilesTest`가 힙 + 실측 힙 밖이 상한의 90% 안인지 본다). `mem_limit`은 상한일 뿐 미리 잡아 두지 않는다.
5. 1에서 넣은 줄을 빼고 다시 배포한다.

## 배포

- CI(`.github/workflows/ci.yml`): PR 과 main 이 아닌 브랜치 푸시마다 `bash ./gradlew build`. Dependabot 브랜치는 PR 로만 돈다. 아티팩트는 실패했을 때의 테스트 보고서만 3일 올린다(비공개 저장소의 저장 공간이 작다. 한도가 차면 빌드가 통과해도 업로드 단계에서 CI 가 실패한다. 그때는 Actions → 실행 → Artifacts 에서 지우거나 만료를 기다린다. 한도는 6~12시간마다 다시 계산된다).
- 배포(`.github/workflows/deploy.yml`): main 에 푸시(머지)되면 자동으로, 또는 수동 실행으로 돈다. 빌드·테스트 → 이미지 빌드·GHCR push(`ghcr.io/minjae5024/music-letter:<커밋 12자리>`, 그 실행의 `GITHUB_TOKEN`) → Tailscale 접속 → `sudo /opt/musicletter/deploy.sh <태그>`. 레지스트리 자격 증명(그 실행의 `GITHUB_TOKEN`)은 SSH 의 stdin 으로 넘기고 `deploy.sh`가 로그인 → pull → 로그아웃한다. 명령줄 인자가 아니라 서버의 ps·로그에 남지 않고, 서버에는 장기 토큰이 없다. 수동 실행의 `mode`는 `deploy`(기본)와 `pull`(이미지만 서버에 받아 둔다. 슬롯·nginx 그대로)이다. 공개 저장소면 `production` 환경에 필수 검토자(본인)를 두어 배포 앞에서 승인을 기다리게 할 수 있다(GitHub Free·Pro·Team 의 비공개 저장소에서는 필수 검토자를 쓸 수 없다). 서버 준비가 끝나기 전에는 Actions → Deploy → `...` → Disable workflow 로 꺼 두고, 준비가 끝나면 Enable workflow. 작업은 브랜치에서 하고 PR 로 main 에 넣는다.
- `deploy.sh`는 블루그린이다. 앱 컨테이너 둘(`ml-app-blue` 172.31.240.21:8083, `ml-app-green` 172.31.240.22:8084) 중 하나만 떠 있고 ml-nginx(호스트 `127.0.0.1:8080`)가 `/opt/musicletter/nginx-upstream/upstream.conf` 한 줄(`server 172.31.240.21:8083;`)로 살아 있는 쪽에 보낸다. 순서: 태그 형식 확인(커밋 12~40자리) → 이미지 준비(stdin 에 자격 증명이 있으면 pull, 없으면 서버에 있는 이미지만 쓴다. 이미지가 없으면 아무것도 바꾸지 않고 멈춘다) → 살아 있는 슬롯 확인(업스트림 파일. 없거나 그 슬롯의 `slots/<슬롯>/IMAGE`가 없으면 첫 배포로 blue) → 배포 직전 DB 덤프(실패하면 아무것도 바꾸지 않고 멈춘다) → 쉬는 슬롯의 `slots/<슬롯>/IMAGE`에 이미지 기록 → 그 슬롯 컨테이너를 다시 만든다(`docker compose --profile app up -d --no-deps --force-recreate app-<슬롯>`) → 호스트 `127.0.0.1:<포트>/healthz`를 60초 본다. 실패하면 그 슬롯만 끄고 `DEPLOY FAILED`(살아 있는 슬롯은 그대로, 서비스는 끊기지 않는다) → 업스트림 파일을 새 슬롯으로 바꾸고 `docker exec ml-nginx nginx -t` → `nginx -s reload` → `http://127.0.0.1:8080/healthz` 확인 → 옛 슬롯 정지(진행 중인 요청은 마무리한다) → `DEPLOY OK <태그> on <슬롯> (<이미지>)`. 옛 슬롯을 끈 뒤 8080 이 답하지 않으면 옛 슬롯을 다시 띄워 되돌린다(`ROLLBACK OK`/`ROLLBACK FAILED`).
- 옛 슬롯의 컨테이너(멈춘 채)와 이미지가 남아 되돌릴 판이 된다. 슬롯의 판은 `slots/<슬롯>/IMAGE`, 살아 있는 슬롯은 업스트림 파일(172.31.240.21:8083 blue, 172.31.240.22:8084 green), 지금 판은 `releases/CURRENT`와 `curl -s http://127.0.0.1:9083/actuator/info`(green 이면 9084)의 `build.commit`, 디스코드 일일 요약의 마지막 줄에서 본다. 배포한 이미지는 `releases/HISTORY`, 실패하거나 되돌린 판 하나는 `releases/FAILED`에 적힌다.
- 이미지는 `HISTORY` 기준 최근 3개만 서버에 남긴다(두 슬롯이 쓰는 이미지와 `CURRENT`는 지우지 않는다).
- 헬스는 통과했는데 화면이 깨졌으면 서버에서 `sudo /opt/musicletter/deploy.sh rollback`. 쉬는 슬롯(바로 전 판)의 컨테이너를 다시 만들어 같은 헬스 확인을 하고 nginx 를 돌린 뒤 지금 슬롯을 끈다. 실패하면 지금 슬롯이 그대로 돈다. 되돌린 판은 `releases/FAILED`에 적히고, 다시 `rollback` 하면 앞으로 돌아온다. 쉬는 슬롯에 이미지 기록이 없거나(첫 배포 뒤) 그 이미지가 서버에 없으면 거절한다.
- 새 판은 옛 컨테이너가 아직 요청을 받는 동안 Flyway 를 돌린다. 마이그레이션은 하위 호환으로 쓴다("DB 변경과 복구"). 예약 잡은 두 컨테이너가 함께 떠도 Redis 잡 락으로 하나만 돈다. 슬롯을 바꾸는 1분쯤은 둘이 함께 떠서 앱 메모리를 2G 까지 쓴다("JVM 메모리 확인").
- 배포 시각: 인스턴스 하나는 늘 떠 있어 재시작 공백은 없다. 그래도 00:10(일일 집계), 04:30·05:00·05:30(영상 정보 갱신·카카오 토큰 갱신·보관 정리), 09:00·09:05(디스코드 요약·임시조치 알림), 21:00(저녁 요약)의 그 몇 분은 피한다. 옛 인스턴스가 잡을 돌리던 중에 꺼지면 잡 마무리 15초를 넘긴 일은 끊기고 락이 TTL 동안 남는다. 매시 20분의 카카오 연결 끊기 재시도와 10분마다의 미처리 신고 확인은 놓쳐도 다음 차례에 다시 돈다.
- 종료는 요청 마무리 20초, 돌던 잡 마무리 15초 안에 끝난다(`spring.lifecycle.timeout-per-shutdown-phase`). Docker 는 40초 기다린 뒤 강제로 끈다(`stop_grace_period: 40s`, `deploy.sh`의 `stop -t 40`).
- Actions는 이미지만 바꾼다. `deploy/`의 스크립트·compose·nginx 설정이 바뀐 판은 서버에서 먼저 다시 설치한다. Ansible 플레이북을 다시 돌리면 된다("서버 준비"). `compose.yml`의 앱 슬롯 정의(`mem_limit`·env)는 다음 배포의 새 슬롯부터 적용된다. 손으로 할 때는 `sudo install -m 755 -o root -g root deploy/deploy.sh deploy/backup.sh deploy/ml-sql.sh /opt/musicletter/`, compose 는 `/opt/musicletter/docker/compose.yml`, nginx 설정은 `/opt/musicletter/docker/nginx/musicletter.conf`에 넣는다. nginx 설정 폴더(`/opt/musicletter/docker/nginx`)는 폴더째 컨테이너의 `/etc/nginx/conf.d`에 붙어 있어 파일을 새로 써도 `sudo docker exec ml-nginx nginx -t && sudo docker exec ml-nginx nginx -s reload`로 반영된다(Ansible 은 바뀌면 이렇게 한다).
- 시험(Gradle 은 돌리지 않는다. `DeployFilesTest`·`DockerFilesTest`가 본문만 정적으로 본다):
  - `bash deploy/test/deploy-sh-test.sh`: `deploy.sh`를 가짜 docker·curl 로 임시 폴더에서 돌린다(Git Bash·Linux, Docker 필요 없음).
  - `bash deploy/test/docker-stack-test.sh`: 운영 스택을 실제 Linux Docker 에서 띄워 MySQL 8.4·Redis 7.4(ACL)·nginx 를 거친 `/healthz`, 게이트웨이를 거친 관리 터널(열림)과 cloudflared 요청(404), 이용자 IP 해시, 127.0.0.1 게시, 로그 파일 소유자를 본다.
  - 이것은 저장소 루트에서 `./gradlew bootJar` 뒤에 돌리고, 버리는 DinD 컨테이너(`docker:27-dind`, `--privileged`) 안에서 돈다. 처음에는 이미지 내려받기로 몇 분 걸린다.
- 필요한 저장소 Secrets와 sudoers 설정은 `deploy.yml` 머리말과 `deploy/sudoers-musicletter.example`에 있다.

### 첫 커밋

Windows의 Git은 실행 권한을 기록하지 않아(core.fileMode=false) 그대로 올리면 `gradlew`가 100644가 되고 Linux의 CI·배포가 `Permission denied`로 멈춘다.

- `.gitattributes`가 `gradlew`·`*.sh`·`deploy/`의 줄 끝을 LF로 고정한다.
- 첫 커밋 전에 실행 권한을 함께 올린다: `git add --chmod=+x gradlew deploy/deploy.sh deploy/backup.sh` (이미 커밋했으면 `git update-index --chmod=+x gradlew` 뒤 다시 커밋).
- 워크플로는 `bash ./gradlew`로 불러서 권한이 빠져도 돈다.

### 패치 관리

- 라이브러리: `.github/dependabot.yml`이 Gradle·npm·GitHub Actions 업데이트를 매주 월요일 10시(KST)에 PR 로 묶어 올린다. 보안 알림은 저장소 Settings → Code security 에서 Dependabot alerts 를 켜 둔다. main 에 합치면 바로 배포되므로 CI 가 통과한 것을 확인하고, 메이저 판 올림은 변경 내역을 읽은 뒤 따로 합친다.
- 워크플로의 액션은 태그가 아니라 커밋 해시로 고정한다(`uses: owner/action@<해시> # v4.4.0`). 배포 워크플로는 Tailscale·SSH 키·GHCR 토큰을 다루므로, 누가 태그를 옮겨도 다른 코드가 돌지 않게 한다. 판 올림은 Dependabot PR 로 받는다.
- 앱 이미지의 JRE(`eclipse-temurin:21-jre-noble`)는 배포마다 Actions 가 새로 받아 빌드하므로 배포하면 따라 올라간다.
- MySQL·Redis·nginx 이미지는 태그(`mysql:8.4`, `redis:7.4-alpine`, `nginx:1.27-alpine`)라 서버가 처음 받은 판에 머문다. 자동으로 올리면 DB 가 예고 없이 다시 뜨므로 **달마다 손으로** 올린다(백업 복원 시험과 같은 날, 예약 잡 시각을 피해서): `cd /opt/musicletter/docker && sudo docker compose pull mysql redis nginx && sudo docker compose up -d mysql redis nginx`. MySQL 이 다시 뜨는 몇 초 동안 앱 요청이 실패할 수 있고(풀이 다시 붙는다), Redis 는 AOF 로 세션·카운터를 되살린다. 끝나면 `curl -s http://127.0.0.1:8080/healthz`. 태그의 판 줄(1.27 등)이 지원 종료되면 `compose.yml`의 태그를 올려 Ansible 로 반영한다.

## 컨테이너 전환

2026-10-25 에 호스트 구성(jar + systemd 템플릿 `musicletter@blue`/`@green`, 호스트 nginx, 다른 서비스와 같이 쓰던 호스트 MySQL 8.0·Redis 7.0)에서 지금의 컨테이너 스택으로 옮겼다(쓰기 정지 약 26초. 호스트 MySQL 덤프를 ml-mysql 에 적재해 표마다 행 수를 맞춰 보고, 호스트 Redis 의 `ml:*` 키를 TTL 째 같은 DB 번호로 옮겼다). 관찰 기간(1주) 뒤 호스트 구성 코드(`app`·`nginx` 역할, `ml_runtime` 분기, `musicletter@.service`, `deploy/slots/`, `deploy/nginx/`, `db-init.sql`)와 한 번 쓴 전환 스크립트(`cutover-to-docker.sh`)·시험(`deploy/test/cutover-test.sh`)을 저장소에서 지웠다. 그 파일과 전환 절차는 `36b043b` 판에 있다(`git show 36b043b:README.md`, `git show 36b043b:deploy/cutover-to-docker.sh`).

서버 정리는 2026-11-01 에 끝냈다. 호스트 MySQL 의 `musicletter` 스키마와 사용자(마지막 덤프는 일일 백업 폴더에 두어 7일 뒤 `backup.sh`가 지운다), 호스트 Redis 의 `ml:*` 키와 ACL 사용자 `musicletter`, systemd 유닛과 슬롯 env(`/etc/musicletter/{blue,green}.env`), 슬롯·릴리스 폴더의 jar, 호스트 nginx 사이트, 전환 스크립트와 전환 덤프(`/var/backups/musicletter-cutover/`)를 지웠다. 호스트 MySQL·Redis 서버 자체, `/etc/musicletter/{mysql,redis}.env`, 슬롯의 `IMAGE`, cloudflared 의 다른 블록은 그대로다(marketprice 등이 쓴다). 호스트 nginx·Java 패키지는 깔린 채 꺼져 있고, 지울지는 따로 정한다.

## DB 변경과 복구

판을 되돌려도 DB 스키마는 되돌아가지 않는다. Flyway는 앞으로만 가고, MySQL은 DDL을 트랜잭션으로 묶지 않는다.

- 새 마이그레이션은 이전 판이 그대로 돌 수 있게 쓴다. 열·표의 이름 변경이나 삭제는 세 번에 나눠 배포한다: ① 새 열(표)을 추가하고 코드가 둘 다 읽고 쓰게 한다 → ② 코드를 새 것으로 전환한다 → ③ 다음 배포에서 옛 것을 지운다. `V3__song_artist.sql`의 `CHANGE COLUMN`과 데이터 `UPDATE`는 출시 전이라 한 번에 했다. 열 삭제는 출시 전에도 나눈다: 같은 배포에서 지우면 슬롯을 바꾸는 동안 옛 슬롯이 실패하고 `deploy.sh rollback` 으로 돌아간 판이 그 표를 읽지 못한다(`letter.review_hold_at`). 출시 뒤에는 이렇게 하지 않는다.
- 한 파일에는 되도록 DDL 하나만 둔다. 중간에 실패하면 앞 문장만 남기 때문이다.

마이그레이션이 실패했을 때(배포 출력에 `DEPLOY FAILED`, `sudo docker logs --tail 100 ml-app-<새 슬롯>`에 `Migration ... failed`나 `Detected failed migration`. 멈춘 컨테이너의 출력은 그 슬롯을 다시 만들 때까지 남고, 같은 줄이 `/var/log/musicletter/app.log`에도 있다):

1. 끌 것은 없다. 옛 슬롯이 그대로 서비스하고 새 슬롯은 `deploy.sh`가 껐다. `ROLLBACK FAILED`는 `rollback` 때나 옛 슬롯이 못 돌아올 때만 나온다.
2. 실패한 마이그레이션을 찾는다: `sudo /opt/musicletter/ml-sql.sh -e "SELECT installed_rank, version, description, success FROM flyway_schema_history ORDER BY installed_rank"`에서 `success = 0`인 행. 그 마이그레이션 파일의 문장 중 어디까지 들어갔는지 `SHOW CREATE TABLE <표>`로 본다.
3. DDL만 남았으면 들어간 문장을 손으로 되돌린다(추가된 열·색인 `DROP` 등). 모두 되돌린 **뒤에만** `DELETE FROM flyway_schema_history WHERE success = 0;`을 실행한다. 순서를 바꾸면 다음 기동 때 같은 마이그레이션이 이미 있는 열에 부딪혀 또 실패한다.
4. 데이터 `UPDATE`가 섞여 되돌리기 어렵다면 배포 직전 덤프로 돌아간다: `gunzip -c /var/backups/musicletter/ml-pre-deploy-<날짜>-<시각>.sql.gz | sudo /opt/musicletter/ml-sql.sh`. 덤프 뒤에 들어온 편지는 사라지므로 마지막 수단이다. `flyway_schema_history`도 덤프 시점으로 돌아가므로 3의 `DELETE`는 하지 않는다. 덤프는 그 안에 있던 표만 지우고 다시 만들므로, 실패한 마이그레이션이 새로 만든 표는 남는다. 복원 전에 `SHOW TABLES`로 보고 그런 표는 `DROP TABLE`로 지운다.
5. `curl -s http://127.0.0.1:8080/healthz`로 살아 있는 슬롯이 멀쩡한지 본다.
6. 마이그레이션을 고쳐 다시 배포한다(기동할 것이 없다). 실패 기록을 지웠으므로 같은 버전 번호를 써도 된다.

## 백업 복원

Google Drive 사본으로 되돌리는 절차다. 출시 전에 로컬 Docker MySQL로 한 번, 그 뒤로는 달마다 해 본다.

Windows PC 에 rclone·age 가 없으면 Drive 웹에서 `ml-<날짜>.sql.gz.age`를 내려받고 `deploy/restore-test.ps1 -AgeFile <파일> -KeyFile <꺼낸 개인키>`로 아래 2·3·5번을 한 번에 한다(Docker 만 있으면 된다. age 는 컨테이너 안에서 돌고 키는 읽기 전용으로 붙인다. 끝나면 임시 컨테이너와 평문 덤프를 지운다. 키 파일은 직접 지운다).

1. 받기: 개인키가 있는 PC에서 `rclone copy gdrive:musicletter-backup/ml-<날짜>.sql.gz.age .`(또는 Drive 웹에서 내려받기).
2. 복호화: `age -d -i musicletter-backup.key -o ml-<날짜>.sql.gz ml-<날짜>.sql.gz.age`. 개인키는 비밀번호 관리자에서 잠시 파일로 꺼냈다가, 끝나면 지운다.
3. 시험 복원(로컬): `docker run -d --name ml-restore -e MYSQL_ROOT_PASSWORD=<임시> -e MYSQL_DATABASE=musicletter mysql:8.4` → `gunzip -c ml-<날짜>.sql.gz | docker exec -i ml-restore mysql -uroot -p<임시> musicletter`.
4. 운영 복원: `scp`로 `.sql.gz`를 서버에 옮긴 뒤 살아 있는 슬롯을 `sudo docker stop -t 40 ml-app-<슬롯>` → `gunzip -c ml-<날짜>.sql.gz | sudo /opt/musicletter/ml-sql.sh`(ml-mysql 의 `musicletter`에 root 로 적재한다). 덤프는 그 안의 표만 지우고 다시 만든다(이후에 생긴 표는 "DB 변경과 복구" 4번처럼 `SHOW TABLES`로 보고 지운다).
5. 확인(운영은 `sudo /opt/musicletter/ml-sql.sh`에서): `SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;`의 마지막 버전이 지금 판의 마이그레이션과 같은지, `SELECT (SELECT COUNT(*) FROM member) m, (SELECT COUNT(*) FROM music_box) b, (SELECT COUNT(*) FROM letter) l, (SELECT COUNT(*) FROM report) r;`가 백업 시점과 맞는지 본다. 운영이면 멈춘 슬롯을 `sudo docker start ml-app-<슬롯>` 하고 `curl -s http://127.0.0.1:8080/healthz`.
6. 금칙어: `age -d -i <키> banned-words-<날짜>.txt.age > banned-words.txt`로 풀고, `/var/lib/musicletter/banned-words.txt`에 musicletter 소유로 넣은 뒤(앱 컨테이너가 이 폴더를 그대로 붙인다) 관리 화면에서 금칙어를 다시 읽는다.
7. 평문 덤프와 꺼낸 키 파일을 지운다(`docker rm -f ml-restore` 포함).

## 관리 화면 접속

공개 도메인의 `/admin`은 cloudflared와 앱이 404로 막고, `http://<Tailscale IP>:8083`에서는 세션·CSRF 쿠키가 Secure라 브라우저가 저장하지 않는다. 그래서 SSH 터널로 서버의 `127.0.0.1:8080`(ml-nginx)을 이 PC의 `localhost:8083`에 붙여 들어간다. ml-nginx 가 살아 있는 슬롯으로 보내므로 어느 슬롯이 떠 있는지 몰라도 된다. 터널로 들어온 요청은 Docker 가 게시한 포트를 지나 컨테이너 안에서 게이트웨이 172.31.240.1 에서 온 것으로 보이고, ml-nginx 는 Host(`localhost:8083`)를 그대로 넘기고 `X-Forwarded-For`에 게이트웨이만 붙인다. 앱(docker 프로필)은 게이트웨이를 관리 허용 대역으로 보아 통과시키고, 로그인 콜백도 요청이 들어온 주소(`http://localhost:8083/login/oauth2/code/<제공자>`)로 돌아온다. cloudflared 를 거친 요청은 같은 게이트웨이에서 와도 `CF-Connecting-IP`가 있어 404 다(`DockerFrontIntegrationTest`, 실제 Docker 에서는 `deploy/test/docker-stack-test.sh`).

관리자 권한은 로그인할 때 세션에 붙지만, 관리 요청(`/admin/**`·`/api/admin/**`)마다 지금의 `ML_ADMIN_PROVIDER_IDS`로 다시 본다. 목록에서 뺀 계정은 다시 배포한 뒤 Redis 에 남은 세션으로 관리 화면을 열면 세션이 끝나고 로그인 화면으로 간다(앱 로그 `admin session revoked`).

1. 이 PC에서 8083을 쓰는 것(로컬 `bootRun` 등)을 먼저 끈다. 콜백을 8083으로 등록했으므로 다른 포트로 바꾸면 로그인이 거절된다.
2. 본인 터미널에서 터널을 연다(창을 열어 둔 동안 유지된다):

   ```bash
   ssh -N -L 8083:127.0.0.1:8080 <사용자>@<서버 Tailscale IP>
   ```

3. 브라우저에서 http://localhost:8083/login 으로 관리자 계정에 로그인한 뒤 http://localhost:8083/admin. 세션은 주소마다 따로라 공개 도메인에서 로그인해 둔 것과 별개다.
4. 끝나면 터널 창을 닫는다.

- Chromium 계열(Chrome·Edge)은 `http://localhost`를 보안 컨텍스트로 보아 Secure 쿠키를 저장한다. 다른 브라우저는 확인하지 않았다.
- 관리자 계정은 연결 체크리스트의 10번(`ML_ADMIN_PROVIDER_IDS`), 콜백 등록은 12번이다. 권한은 로그인할 때 붙으므로 값을 바꾸면 다시 로그인한다.
- 로그인이 `/login?error`로 끝나면 제공자 콘솔에 localhost 콜백이 등록돼 있는지, 브라우저 주소가 `127.0.0.1`이 아니라 `localhost`인지 본다.

## 관측과 경보

메트릭·로그는 서버의 Grafana Alloy(`deploy/alloy/config.alloy`)가 모아 Grafana Cloud(무료 플랜)로 보낸다. 서버에 Prometheus·Loki·Grafana 를 띄우지 않는 이유는 메모리(앱 1G + MySQL + Redis)와, 서버가 통째로 꺼진 것을 바깥에서 봐야 하기 때문이다(아래 "수집 끊김"). 보내는 곳은 `/etc/alloy/secrets.env` 의 주소·키뿐이라 다른 Prometheus·Loki 로 바꿔도 설정은 그대로다.

- 로그 파일은 90일(관리자 열람 기록은 1년) 둔다. 압축한 파일의 합이 `app` 2GB, `access` 3GB 를 넘으면 오래된 날짜부터 지운다(`logback-spring.xml`). `admin.log`는 크기 상한이 없다. 해시가 붙은 정적 파일(`/assets/**`) 요청은 접속 로그에 남기지 않는다.
- 모으는 것: 두 슬롯의 `/actuator/prometheus`(127.0.0.1:9083·9084, 15초, 라벨 `slot=blue|green`), 서버 CPU·메모리·디스크·부하·네트워크, `/var/log/musicletter/{app,access,admin}.log`(앱 컨테이너가 호스트 폴더에 그대로 쓴다), 저널(alloy. 앱·nginx 컨테이너의 출력은 서버의 `sudo docker logs`에 있다). 쉬는 슬롯의 `up=0` 은 정상이고 대시보드·경보는 두 슬롯을 합쳐(max/sum) 본다.
- 컨테이너의 콘솔 출력은 저널이 아니라 Docker 로그(json-file, 10MB×3)에 남고 Alloy 는 모으지 않는다. 앱의 줄은 app.log 와 같고, JVM 기동 실패·메모리 부족 메시지처럼 로그 파일 밖의 출력은 `sudo docker logs ml-app-<슬롯>`, ml-nginx 오류 로그는 `sudo docker logs ml-nginx`에서 본다.
- 로그 라벨은 `file`, `level`(app.log), `method`·`status`(access.log), `unit`·`level`(저널)뿐이다. uri·요청 ID 는 줄 안에서 `|= "..."` 로 찾는다. IP 원값은 애초에 파일에 없다.
- 시리즈 수(무료 한도 1만): 지연 히스토그램은 SLO 버킷(50ms~5s, `application.yml`)만 내고 `*_created` 는 버린다. 서버 지표는 수집기 9개만 켠다. 앱의 `job` 태그(잡 이름)는 Prometheus 의 `job` 과 겹쳐 `exported_job` 으로 온다. 잡 마지막 성공 시각은 재시작·슬롯 교체 뒤에도 Redis(`ml:job:last:*`)에서 복원해 게이지가 비지 않는다.

가입과 키:

1. grafana.com 에서 무료 계정과 스택을 만든다.
2. 스택 포털의 Prometheus 와 Loki 의 Details 에서 URL 과 User/Instance ID 를, Access Policies 에서 `metrics:write` + `logs:write` 토큰을 만든다.
3. `deploy/alloy/secrets.env.example` 을 서버의 `/etc/alloy/secrets.env`(root:alloy, 640)로 복사해 채운다. Alloy 설치, 유닛의 `EnvironmentFile` 드롭인, `alloy` 사용자의 `musicletter`·`systemd-journal` 그룹은 Ansible 이 한다("서버 준비"). 설정을 바꿨으면 `sudo systemctl reload alloy`, 비밀값을 바꿨으면 `restart`.
4. 서버에서 `journalctl -u alloy -n 50` 에 remote write 오류가 없고, Grafana 의 Explore 에서 `up{job="musicletter"}` 와 `{app="musicletter"}` 가 보이면 된다.

대시보드·경보 올리기(이 PC 에서, python3 + PyYAML 필요: `pip install pyyaml`):

```bash
GRAFANA_URL=https://<스택>.grafana.net GRAFANA_TOKEN=<서비스 계정 토큰> GRAFANA_DISCORD_WEBHOOK_URL=<디스코드 웹훅> deploy/grafana/apply.sh
```

- 서비스 계정 토큰: Administration → Service accounts, 역할 Admin(경보 프로비저닝·폴더 생성 권한). 토큰과 웹훅은 환경 변수로만 주고 어디에도 적지 않는다. 웹훅은 처음 한 번(또는 바꿀 때)만 준다. `--dry-run` 이면 보내지 않고 내용만 보여 준다.
- 올리는 것: 폴더 "Music Letter", 대시보드 `deploy/grafana/dashboards/musicletter.json`(uid `musicletter`, 덮어쓰기), 연락처 `musicletter-discord`, 경보 규칙 `deploy/grafana/alerts/musicletter.yaml`(그룹 단위로 통째로 바꾼다. 화면에서 고친 규칙은 다음 실행 때 파일 내용으로 돌아간다).
- Grafana 경보는 앱이 스스로 알릴 수 없는 것만 맡는다: 앱 다운(두 슬롯 모두 `up=0`, 2분), **수집 끊김**(메트릭이 5분 넘게 안 오면 "데이터 없음" 을 경보로 본다. 서버·네트워크·alloy 가 죽어도 Grafana Cloud 쪽에서 평가하므로 울린다. 마지막 표본 뒤 10분쯤. 바깥에서 보는 가동 확인을 대신한다), 5xx 2%(5분), p95 2초(10분), DB 풀 대기(5분), 아웃박스 실패 증가, 잡 미실행(날마다 도는 잡 26시간·분 단위 잡 30분), 디스크 85%, 사용 가능 메모리 10%. 신고·배치 잡 실패·발신 한도·설정 문제는 전처럼 앱이 디스코드로 직접 보낸다(`ML_DISCORD_WEBHOOK_URL`). 두 알림을 같은 채널로 받아도 된다.
- 서버를 끄거나 alloy 를 멈추는 작업이면 "수집 끊김" 이 울린다. 알고 하는 일이면 Alerting → Silences 로 그 시간을 막는다.
- 파일 검사: `ObservabilityFilesTest`가 대시보드의 `ml_*` 메트릭이 코드에 있는지, Alloy 설정이 포트·로그 경로를 앱 설정과 같게 쓰는지, 경보 YAML 의 uid 가 겹치지 않는지 본다. Alloy 문법은 `docker run --rm -v "<deploy/alloy 절대 경로>:/c" -e GCLOUD_HOSTED_METRICS_URL=x -e GCLOUD_HOSTED_METRICS_ID=x -e GCLOUD_HOSTED_LOGS_URL=x -e GCLOUD_HOSTED_LOGS_ID=x -e GCLOUD_RW_API_KEY=x grafana/alloy:latest validate /c/config.alloy` 로 본다.

## 긴급 정지

괴롭힘·스팸 편지가 몰릴 때 보내기를 모두 막는다.

- `/etc/musicletter.env`에 `ML_RL_GLOBAL_SEND_PER_MIN=0`을 넣고 서버에서 같은 판을 다시 배포한다: `sudo /opt/musicletter/deploy.sh "$(sudo cut -d: -f2 /opt/musicletter/releases/CURRENT)"`(서버에 있는 이미지로 1분쯤, 끊기지 않는다. "설정"). `docker restart`는 env 를 다시 읽지 않으므로 쓰지 않는다. 모든 보내기가 "지금 보내는 사람이 많아요" 응답으로 막힌다. 박스 열람·수신함·공개 목록은 그대로다.
- 풀 때는 그 줄을 지우고 다시 같은 판을 배포한다.
- 긴급 정지는 Redis 없이 설정값만으로 막으므로 Redis 가 내려가 있어도 듣는다. Redis 가 내려가 있는 동안 다른 발신 제한은 꺼지고(막지 않고 통과), 봇 확인(Turnstile 키가 있을 때)은 모든 보내기에 요구하며, 유튜브 검색·링크 확인은 쓴 양을 셀 수 없어 막고 직접 적기로 안내한다. `/healthz`의 `redis`를 먼저 본다. Redis가 몇 분 넘게 응답하지 않으면 디스코드로 경보가 온다.

## 약관·처리방침 바꾸기

약관 3조·12조와 처리방침 12항은 시행 7일 전(회원에게 불리하면 30일 전) 공지를 약속한다. 화면에 공지 띠 같은 장치는 없으므로 배포로 공지한다.

1. 바뀌는 내용과 시행일을 적은 공지 문구를 첫 화면(`frontend/src/pages/Home.tsx`)과 해당 정책 페이지(`frontend/src/pages/Policy.tsx`) 머리에 넣어 배포한다. 본문은 아직 바꾸지 않는다.
2. 7일(불리하면 30일) 뒤 본문을 바꾸고 `MemberTerms.TERMS_VERSION`·`PRIVACY_VERSION`을 시행일로 올려 배포한다. 공지 문구는 이때 내린다.
3. 바꾸기 전 판의 커밋에 git 태그(예: `terms-2026-10-05`)를 남겨 예전 본문을 찾을 수 있게 한다.

출시 전(회원이 없을 때)에는 공지 없이 본문을 고치고 시행일만 공개일로 맞춘다.

## 배포 뒤 확인

1. `curl -s http://127.0.0.1:8080/healthz` → `{"db":"ok","redis":"ok","status":"ok"}`(ml-nginx → 살아 있는 슬롯). 살아 있는 슬롯은 `cat /opt/musicletter/nginx-upstream/upstream.conf`(172.31.240.21:8083 blue, 172.31.240.22:8084 green)와 `sudo docker ps -a --filter name=ml-app`(하나만 Up, 옛 슬롯은 Exited 로 남는다). ml-nginx·ml-mysql·ml-redis 는 `sudo docker ps`에서 Up(ml-mysql·ml-redis 는 healthy). 그 슬롯 포트로도 한 번: `curl -s http://127.0.0.1:8083/healthz`(green 이면 8084). 판은 `curl -s http://127.0.0.1:9083/actuator/info`(green 이면 9084)의 `build.commit`.
2. 바깥에서 `https://<도메인>/admin`·`/api/admin/dashboard` → 404. SSH 터널("관리 화면 접속")로 `http://localhost:8083/admin`에 들어가 관리자로 로그인 → 대시보드가 열린다 → 7번의 신고를 조치(숨김 등)하면 성공하고 신고자 결과 메일이 온다(메일을 켠 경우).
3. 카카오·Google로 가입(만 14세 확인 화면) → 박스 만들기 → 다른 기기·시크릿 창에서 노래 보내기.
4. 이메일 인증 → 새 편지 알림 메일(메일을 켠 경우), 카카오 연결 → 나에게 보내기 알림. 카카오 알림의 버튼을 눌러 서비스 화면이 열리는지 본다(열리지 않으면 연결 체크리스트의 3번 Web 사이트 도메인 등록).
   - 메일을 끈 경우(`ML_MAIL_MODE=disabled`)에는 대신: `/api/session`의 `site.mailEnabled`가 `false`(`mailMode`는 `disabled`), 완료 화면·가입 확인·알림 설정 화면에 이메일 칸이 없고, 관리 화면 대시보드의 메일 모드가 `disabled`다. 5·7의 메일은 오지 않는다.
5. (메일을 켠 경우) 알림 메일을 Gmail과 네이버 메일 두 곳에서 받아, 받은편지함에 들어왔는지(스팸함이 아닌지), 보낸 사람이 "Music Letter"로 보이는지, 답장하면 문의 메일(`ML_CONTACT_EMAIL`)로 가는지 본다.
6. 박스 링크를 인스타그램 DM·스레드·카카오톡에 붙여 미리보기 카드가 뜨는지 본다. 카카오톡에 시험 때의 옛 미리보기가 남아 있으면 developers.kakao.com의 [도구] → [공유 디버거]에 주소를 넣고 캐시를 지운다.
7. 편지 공개 → 박스 페이지·스토리 카드 저장, 다른 회원으로 공개 신고 → 디스코드 알림 → 관리 화면 조치 → 신고자 결과 메일(메일을 켠 경우. 신고한 회원이 알림용 이메일을 인증해 두어야 온다).
8. 관리 화면 대시보드의 쿼터·메일 예산(메일을 켠 경우)·잡 마지막 성공 시각.
9. 카카오 시험 계정으로 가입 → 탈퇴한 뒤, 카카오 계정의 [연결된 서비스 관리]에서 Music Letter 가 사라졌는지 본다. 카카오 알림을 해제했을 때는 동의 항목에서 카카오톡 메시지 전송이 빠졌는지 본다.
10. 시험 데이터 정리. 화면에서 시험 박스를 지우고 시험 계정은 탈퇴한 뒤, `sudo /opt/musicletter/ml-sql.sh` 한 세션에서 차례로 실행한다(임시 표는 세션이 끝나면 사라진다). 관리자 계정은 남기므로 '수신자 7일 재방문' 분모에 1명 남는다.

    ```sql
    -- 1) 시험 박스 찾기. 화면에서 지운 박스는 status = DELETED 로 남는다.
    SELECT id, slug, title, status, created_at FROM music_box ORDER BY id;
    -- 2) 대상 담기. 박스 id는 1의 결과로 바꾼다(DELETED 가 아닌 박스는 들어가지 않는다).
    CREATE TEMPORARY TABLE test_box (id BIGINT UNSIGNED PRIMARY KEY);
    INSERT INTO test_box SELECT id FROM music_box WHERE status = 'DELETED' AND id IN (11, 12);
    CREATE TEMPORARY TABLE test_member (id BIGINT UNSIGNED PRIMARY KEY);
    INSERT INTO test_member SELECT DISTINCT e.member_id FROM event_log e LEFT JOIN member m ON m.id = e.member_id WHERE e.member_id IS NOT NULL AND m.id IS NULL;
    CREATE TEMPORARY TABLE test_actor (h CHAR(64) PRIMARY KEY);
    INSERT INTO test_actor SELECT DISTINCT actor_hash FROM event_log WHERE actor_hash IS NOT NULL AND box_id IN (SELECT id FROM test_box);
    -- 3) 건수 확인. 마지막 줄(type NULL)이 합계다.
    SELECT type, COUNT(*) AS n FROM event_log WHERE box_id IN (SELECT id FROM test_box) OR member_id IN (SELECT id FROM test_member) OR (box_id IS NULL AND actor_hash IN (SELECT h FROM test_actor)) GROUP BY type WITH ROLLUP;
    SELECT COUNT(*) FROM letter WHERE box_id IN (SELECT id FROM test_box);
    SELECT COUNT(*) FROM report WHERE box_id IN (SELECT id FROM test_box);
    -- 4) 지우기. 각 DELETE 의 "rows affected"가 3의 건수와 같으면 COMMIT, 다르면 ROLLBACK.
    START TRANSACTION;
    DELETE FROM event_log WHERE box_id IN (SELECT id FROM test_box) OR member_id IN (SELECT id FROM test_member) OR (box_id IS NULL AND actor_hash IN (SELECT h FROM test_actor));
    DELETE FROM report WHERE box_id IN (SELECT id FROM test_box);
    DELETE FROM music_box WHERE id IN (SELECT id FROM test_box);  -- 편지·알림 구독은 FK CASCADE로 함께 지워진다
    COMMIT;
    -- 5) 날짜별 기록: 출시 전 날짜의 행을 지운다.
    SELECT metric_date, box_views, letters_sent, boxes_created, reports_created FROM daily_metrics ORDER BY metric_date;
    DELETE FROM daily_metrics WHERE metric_date < '<출시일 YYYY-MM-DD, KST>';
    ```

    지우는 범위는 탈퇴한 계정의 기록, 시험 박스에 남은 기록, 그 박스에 편지를 보낸 브라우저의 검색·링크 기록(박스 없는 것만)이다. 2주 신호는 `event_log`·`music_box`에서 바로 세므로 지우는 즉시 맞는다. 출시 뒤 날짜에 시험 기록이 섞였다면 관리 화면 잡 목록에서 '일일 집계'를 실행한다(어제까지 3일을 다시 센다).
11. Grafana 대시보드 "Music Letter": "활성 슬롯" 에 새 슬롯만 UP 이고 "가동 시간" 이 0 부터 다시 센다. "잡 마지막 성공" 이 재시작 뒤에도 비어 있지 않다(Redis 에서 복원). 로그 패널(app.log·접속 로그)에 배포 뒤 줄이 들어온다.
12. Alerting → Alert rules 에서 "앱 다운"·"수집 끊김" 이 Normal 이고, 배포 중 울린 것이 있으면 풀렸는지 본다.

## 인앱 브라우저 실기기 점검

박스 링크는 주로 카카오톡·인스타그램 앱 안의 브라우저에서 열린다. Google 은 앱 안 브라우저의 로그인을 막고(403 disallowed_useragent), 앱마다 내려받기·클립보드·뒤로 가기 동작이 다르다. 출시 전과 화면을 크게 바꾼 뒤에 실제 휴대폰으로 확인한다. 박스 링크와 카카오톡 알림 링크(수신함)를 각각 열어 본다.

| 확인할 것 | 카톡 iOS | 카톡 안드로이드 | 인스타 iOS | 인스타 안드로이드 |
|---|---|---|---|---|
| 로그인 화면: 카톡은 기본 브라우저로 저절로 넘어가고, 안드로이드 인스타는 "기본 브라우저로 열기", iOS 인스타는 안내와 "주소 복사"가 보인다 | | | | |
| 카카오 로그인(앱 안·넘어간 브라우저) | | | | |
| 네이버 로그인(앱 안·넘어간 브라우저) | | | | |
| Google 로그인: 앱 안에서는 버튼이 꺼져 있고, 넘어간 브라우저에서는 된다 | | | | |
| 카톡 알림 링크로 연 수신함이 이미 로그인된 기본 브라우저에서 열린다 | | | | |
| 카드 저장: 공유 시트의 "이미지 저장"이나 길게 눌러 저장한 카드가 사진 앱에 들어간다 | | | | |
| 노래 재생(편지 모달, 보내기의 미리 듣기) | | | | |
| 링크 복사·공유 버튼, 카드 저장 때 박스 링크 복사 | | | | |
| 편지 모달을 연 채 뒤로 가기를 누르면 모달만 닫힌다 | | | | |
