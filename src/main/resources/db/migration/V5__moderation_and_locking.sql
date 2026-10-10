-- V5 (2026-10-06): 출시 전 점검 반영(데이터·관리).
-- 1) 박스·편지에 낙관적 잠금 버전. 낡은 엔티티가 letter_count 같은 값을 덮어쓰면 실패로 드러난다.
-- 2) 박스: 주인의 "편지 받기 잠시 멈춤", 관리자 정지, 새 편지 알림 묶음(마지막 알림 시각·모아 보낼 대기 알림).
-- 3) 관리자가 막은 발신자(브라우저 구분값 해시, 모든 박스에 적용). 기한이 지나면 정리 잡이 지운다.
-- 4) event_log 보관 정리(created_at 범위 삭제)가 표 전체를 훑지 않게 인덱스를 더한다.

ALTER TABLE music_box
  ADD COLUMN paused_at       DATETIME(6)     NULL COMMENT '주인이 편지 받기를 멈춘 시각(NULL=받는 중)' AFTER opened_at,
  ADD COLUMN suspended_at    DATETIME(6)     NULL COMMENT '관리자가 정지한 시각(공개 페이지·보내기 410)' AFTER paused_at,
  ADD COLUMN notify_last_at  DATETIME(6)     NULL COMMENT '마지막으로 보냈거나 예약한 새 편지 알림 시각' AFTER suspended_at,
  ADD COLUMN notify_batch_id BIGINT UNSIGNED NULL COMMENT '모아 보낼 대기 알림(notification_outbox.id)' AFTER notify_last_at,
  ADD COLUMN version         BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '낙관적 잠금' AFTER updated_at;

ALTER TABLE letter
  ADD COLUMN version BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '낙관적 잠금' AFTER created_at;

CREATE TABLE sender_ban (
  id                 BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  sender_token_hash  CHAR(64)        NOT NULL,
  letter_public_id   CHAR(26)        NULL COMMENT '차단할 때 본 편지',
  note               VARCHAR(200)    NULL,
  created_by         BIGINT UNSIGNED NULL COMMENT '조치한 관리자 member.id(FK 없음)',
  created_at         DATETIME(6)     NOT NULL,
  expires_at         DATETIME(6)     NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sender_ban_token (sender_token_hash),
  KEY ix_sender_ban_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE event_log
  ADD KEY ix_event_created (created_at);
