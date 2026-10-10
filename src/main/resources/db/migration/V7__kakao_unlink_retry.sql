-- V7 (2026-10-11): 탈퇴할 때 카카오 연결 끊기(POST /v1/user/unlink)에 실패한 건의 재시도 대상.
-- 탈퇴 트랜잭션 안에서 행을 넣고, 커밋 뒤 바로 한 번 끊어 보고 성공하면 지운다. 실패하면 매시 20분 잡이 어드민 키로 다시 끊는다.
-- 카카오 회원번호만 둔다(토큰·회원 번호 없음). 성공하거나, 8번 실패하거나, 7일이 지나면 행을 지운다.

CREATE TABLE kakao_unlink_retry (
  id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT,
  kakao_user_id    VARCHAR(64)      NOT NULL COMMENT '연결을 끊을 카카오 회원번호',
  attempts         TINYINT UNSIGNED NOT NULL DEFAULT 0,
  next_attempt_at  DATETIME(6)      NOT NULL,
  last_error       VARCHAR(120)     NULL,
  created_at       DATETIME(6)      NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_kakao_unlink_user (kakao_user_id),
  KEY ix_kakao_unlink_next (next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
