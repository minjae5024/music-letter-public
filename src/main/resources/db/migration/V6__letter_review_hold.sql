-- V6 (2026-10-11): 공개 신고는 로그인한 회원만 하고, 신고가 무겁거나 겹치면 공개를 자동으로 멈춘다.
-- 공개가 자동으로 취소된 편지는 받은 상태(RECEIVED)로 돌리고 이 칸에 시각을 남긴다. 값이 있는 동안 주인은 다시 공개할 수 없고,
-- 운영자가 조치(숨김·임시조치·삭제)하거나 그 편지의 남은 신고를 모두 기각하면 비운다.
-- 신고한 회원은 V1 의 report.reporter_member_id 에 남긴다. report.contact_email 은 이전 신고 때문에 두고 새로 쓰지 않는다.
-- 이전 jar 는 이 칸을 모르고 그대로 돈다(NULL 허용, 기본값 없음).
ALTER TABLE letter
  ADD COLUMN review_hold_at DATETIME(6) NULL COMMENT '공개 신고로 공개가 자동 취소된 시각(운영자 결정 전까지 다시 공개 불가)' AFTER admin_block_until;
