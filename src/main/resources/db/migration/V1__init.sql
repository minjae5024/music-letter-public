-- Music Letter V1. 모든 DATETIME(6)은 UTC. 문자셋 utf8mb4.
-- 배포 뒤에는 이 파일을 고치지 않는다. 변경은 V2 이후로 추가한다.

CREATE TABLE member (
  id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  provider          VARCHAR(16)  NOT NULL COMMENT 'NAVER | KAKAO | GOOGLE',
  provider_user_id  VARCHAR(128) NOT NULL,
  email             VARCHAR(254) NULL,
  email_verified_at DATETIME(6)  NULL,
  notify_channel    VARCHAR(16)  NOT NULL DEFAULT 'NONE' COMMENT 'NONE | EMAIL | KAKAO',
  notify_issue      VARCHAR(32)  NULL COMMENT '알림 채널 문제 배너(KAKAO_DISCONNECTED 등)',
  role              VARCHAR(16)  NOT NULL DEFAULT 'MEMBER' COMMENT 'MEMBER | ADMIN',
  age_confirmed_at  DATETIME(6)  NOT NULL,
  last_seen_at      DATETIME(6)  NULL,
  created_at        DATETIME(6)  NOT NULL,
  updated_at        DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_member_provider (provider, provider_user_id),
  KEY ix_member_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE member_terms (
  id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  member_id        BIGINT UNSIGNED NOT NULL,
  terms_version    VARCHAR(16) NOT NULL,
  privacy_version  VARCHAR(16) NOT NULL,
  age_over_14      TINYINT(1)  NOT NULL,
  agreed_at        DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  KEY ix_member_terms_member (member_id),
  CONSTRAINT fk_member_terms_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE email_verification (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  member_id   BIGINT UNSIGNED NOT NULL,
  email       VARCHAR(254) NOT NULL,
  token_hash  CHAR(64)     NOT NULL,
  expires_at  DATETIME(6)  NOT NULL,
  used_at     DATETIME(6)  NULL,
  created_at  DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_email_verification_token (token_hash),
  KEY ix_email_verification_member (member_id),
  KEY ix_email_verification_expires (expires_at),
  CONSTRAINT fk_email_verification_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE kakao_token (
  member_id          BIGINT UNSIGNED NOT NULL,
  kakao_user_id      VARCHAR(64)     NOT NULL,
  access_token_enc   VARBINARY(2048) NOT NULL,
  refresh_token_enc  VARBINARY(2048) NOT NULL,
  access_expires_at  DATETIME(6)     NOT NULL,
  refresh_expires_at DATETIME(6)     NOT NULL,
  scopes             VARCHAR(200)    NOT NULL,
  last_refresh_at    DATETIME(6)     NULL,
  fail_count         TINYINT UNSIGNED NOT NULL DEFAULT 0,
  updated_at         DATETIME(6)     NOT NULL,
  PRIMARY KEY (member_id),
  KEY ix_kakao_token_refresh_exp (refresh_expires_at),
  CONSTRAINT fk_kakao_token_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE music_box (
  id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  member_id        BIGINT UNSIGNED NULL,
  slug             CHAR(8)      NOT NULL,
  title            VARCHAR(30)  NOT NULL,
  description      VARCHAR(80)  NULL,
  seal_until       DATETIME(6)  NULL,
  opened_at        DATETIME(6)  NULL,
  status           VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE | DELETED',
  letter_count     INT UNSIGNED NOT NULL DEFAULT 0,
  published_count  INT UNSIGNED NOT NULL DEFAULT 0,
  deleted_at       DATETIME(6)  NULL,
  created_at       DATETIME(6)  NOT NULL,
  updated_at       DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_music_box_slug (slug),
  KEY ix_music_box_member (member_id, status),
  KEY ix_music_box_seal (seal_until, opened_at),
  KEY ix_music_box_created (created_at),
  CONSTRAINT fk_music_box_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE letter (
  id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  public_id            CHAR(26)     NOT NULL COMMENT 'ULID',
  box_id               BIGINT UNSIGNED NOT NULL,
  seq_no               INT UNSIGNED NOT NULL COMMENT '박스 안 n통째',
  submit_key           CHAR(36)     NOT NULL COMMENT '폼 멱등 키(UUID)',
  video_id             CHAR(11)     NOT NULL,
  video_title          VARCHAR(200) NULL,
  channel_title        VARCHAR(100) NULL,
  thumbnail_url        VARCHAR(300) NULL,
  duration_seconds     INT UNSIGNED NULL,
  embeddable           TINYINT(1)   NULL COMMENT 'NULL=확인 불가',
  snapshot_fetched_at  DATETIME(6)  NULL,
  message              VARCHAR(100) NULL,
  nickname             VARCHAR(20)  NULL,
  source               VARCHAR(8)   NOT NULL COMMENT 'SEARCH | URL',
  sender_token_hash    CHAR(64)     NULL,
  sender_ip_hash       CHAR(64)     NULL,
  sender_ua            VARCHAR(200) NULL,
  status               VARCHAR(16)  NOT NULL DEFAULT 'RECEIVED' COMMENT 'RECEIVED | PUBLISHED | HIDDEN | ADMIN_BLOCKED | DELETED',
  read_at              DATETIME(6)  NULL,
  published_at         DATETIME(6)  NULL,
  hidden_at            DATETIME(6)  NULL,
  admin_block_until    DATETIME(6)  NULL,
  deleted_at           DATETIME(6)  NULL,
  created_at           DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_letter_public_id (public_id),
  UNIQUE KEY uk_letter_submit_key (submit_key),
  UNIQUE KEY uk_letter_box_seq (box_id, seq_no),
  KEY ix_letter_box_status_created (box_id, status, created_at),
  KEY ix_letter_video (video_id, created_at),
  KEY ix_letter_sender_token (sender_token_hash, created_at),
  KEY ix_letter_snapshot (snapshot_fetched_at),
  KEY ix_letter_deleted (status, deleted_at),
  KEY ix_letter_admin_block (admin_block_until),
  KEY ix_letter_created (created_at),
  CONSTRAINT fk_letter_box FOREIGN KEY (box_id) REFERENCES music_box (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE sender_block (
  id                 BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  member_id          BIGINT UNSIGNED NOT NULL,
  sender_token_hash  CHAR(64)    NOT NULL,
  created_at         DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sender_block (member_id, sender_token_hash),
  CONSTRAINT fk_sender_block_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE letter_notify_subscription (
  id                 BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  letter_id          BIGINT UNSIGNED NOT NULL,
  email              VARCHAR(254) NOT NULL,
  unsubscribe_token  CHAR(32)     NOT NULL,
  notified_at        DATETIME(6)  NULL,
  created_at         DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_lns_letter (letter_id),
  UNIQUE KEY uk_lns_unsub (unsubscribe_token),
  KEY ix_lns_created (created_at),
  CONSTRAINT fk_lns_letter FOREIGN KEY (letter_id) REFERENCES letter (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE report (
  id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  letter_id           BIGINT UNSIGNED NULL,
  letter_public_id    CHAR(26)     NOT NULL,
  box_id              BIGINT UNSIGNED NULL,
  reporter_type       VARCHAR(8)   NOT NULL COMMENT 'MEMBER | PUBLIC',
  reporter_member_id  BIGINT UNSIGNED NULL,
  contact_email       VARCHAR(254) NULL,
  reason              VARCHAR(32)  NOT NULL COMMENT 'HARASSMENT | SEXUAL | SPAM | PRIVACY | RIGHTS | OTHER',
  detail              VARCHAR(500) NULL,
  message_snapshot    VARCHAR(100) NULL,
  nickname_snapshot   VARCHAR(20)  NULL,
  video_id            CHAR(11)     NOT NULL,
  sender_token_hash   CHAR(64)     NULL,
  status              VARCHAR(16)  NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN | ACTIONED | DISMISSED',
  action              VARCHAR(16)  NULL COMMENT 'HIDE | TEMP_BLOCK | DELETE | NONE',
  temp_block_until    DATETIME(6)  NULL,
  admin_note          VARCHAR(500) NULL,
  created_at          DATETIME(6)  NOT NULL,
  actioned_at         DATETIME(6)  NULL,
  PRIMARY KEY (id),
  KEY ix_report_status_created (status, created_at),
  KEY ix_report_letter (letter_id),
  KEY ix_report_sender (sender_token_hash),
  KEY ix_report_temp_block (temp_block_until),
  KEY ix_report_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE notification_outbox (
  id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  dedupe_key       VARCHAR(120) NOT NULL COMMENT '같은 알림의 중복 생성을 막는 키',
  channel          VARCHAR(8)   NOT NULL COMMENT 'EMAIL | KAKAO',
  type             VARCHAR(24)  NOT NULL COMMENT 'LETTER_RECEIVED | SEAL_OPENED | DIGEST | EMAIL_VERIFY | SENDER_NOTIFY | REPORT_RESULT',
  member_id        BIGINT UNSIGNED NULL,
  recipient        VARCHAR(254) NULL COMMENT '회원이 아닌 수신 주소(발송 뒤 비움)',
  ref_type         VARCHAR(16)  NOT NULL COMMENT 'LETTER | BOX | MEMBER | VERIFY | REPORT | DAY',
  ref_id           BIGINT UNSIGNED NOT NULL,
  payload          JSON         NOT NULL,
  status           VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING | SENT | FAILED | SKIPPED_DIGEST | CANCELLED',
  attempts         TINYINT UNSIGNED NOT NULL DEFAULT 0,
  next_attempt_at  DATETIME(6)  NOT NULL,
  last_error       VARCHAR(300) NULL,
  created_at       DATETIME(6)  NOT NULL,
  sent_at          DATETIME(6)  NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_outbox_dedupe (dedupe_key),
  KEY ix_outbox_pending (status, next_attempt_at),
  KEY ix_outbox_member (member_id, created_at),
  KEY ix_outbox_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE quota_daily (
  date_pt         DATE         NOT NULL COMMENT 'America/Los_Angeles 날짜',
  search_calls    INT UNSIGNED NOT NULL DEFAULT 0,
  units_used      INT UNSIGNED NOT NULL DEFAULT 0,
  search_blocked  INT UNSIGNED NOT NULL DEFAULT 0,
  updated_at      DATETIME(6)  NOT NULL,
  PRIMARY KEY (date_pt)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE event_log (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  type        VARCHAR(32)  NOT NULL,
  box_id      BIGINT UNSIGNED NULL,
  member_id   BIGINT UNSIGNED NULL,
  actor_hash  CHAR(64)     NULL COMMENT '발신자 토큰 해시(IP 아님)',
  meta        JSON         NULL,
  created_at  DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  KEY ix_event_type_created (type, created_at),
  KEY ix_event_box (box_id, created_at),
  KEY ix_event_member (member_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE daily_metrics (
  metric_date                DATE         NOT NULL COMMENT 'Asia/Seoul 날짜',
  box_views                  INT UNSIGNED NOT NULL DEFAULT 0,
  box_view_actors            INT UNSIGNED NOT NULL DEFAULT 0,
  send_page_views            INT UNSIGNED NOT NULL DEFAULT 0,
  letters_sent               INT UNSIGNED NOT NULL DEFAULT 0,
  senders_unique             INT UNSIGNED NOT NULL DEFAULT 0,
  boxes_created              INT UNSIGNED NOT NULL DEFAULT 0,
  boxes_created_from_letter  INT UNSIGNED NOT NULL DEFAULT 0,
  members_created            INT UNSIGNED NOT NULL DEFAULT 0,
  members_returning          INT UNSIGNED NOT NULL DEFAULT 0,
  letters_published          INT UNSIGNED NOT NULL DEFAULT 0,
  cards_saved                INT UNSIGNED NOT NULL DEFAULT 0,
  reports_created            INT UNSIGNED NOT NULL DEFAULT 0,
  filter_blocked             INT UNSIGNED NOT NULL DEFAULT 0,
  ratelimit_hits             INT UNSIGNED NOT NULL DEFAULT 0,
  search_hits                INT UNSIGNED NOT NULL DEFAULT 0,
  search_misses              INT UNSIGNED NOT NULL DEFAULT 0,
  search_unavailable         INT UNSIGNED NOT NULL DEFAULT 0,
  mail_sent                  INT UNSIGNED NOT NULL DEFAULT 0,
  kakao_sent                 INT UNSIGNED NOT NULL DEFAULT 0,
  created_at                 DATETIME(6)  NOT NULL,
  PRIMARY KEY (metric_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
