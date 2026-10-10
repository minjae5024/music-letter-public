-- V2 (2026-10-05): 노래를 직접 적어 보내기를 기본으로 한다.
-- 직접 적은 편지는 영상이 없으므로 video_id 를 선택 값으로 바꾸고, 적은 글은 song_text 에 둔다.
-- 검색·링크로 고른 편지는 지금처럼 video_id 와 영상 정보(30일 규칙 대상)를 갖는다.

ALTER TABLE letter
  MODIFY COLUMN video_id CHAR(11) NULL COMMENT '검색·링크로 고른 영상(직접 적은 편지는 NULL)',
  ADD COLUMN song_text VARCHAR(100) NULL COMMENT '발신자가 직접 적은 노래(예: 가수 - 제목)' AFTER video_id,
  MODIFY COLUMN source VARCHAR(8) NOT NULL COMMENT 'TEXT | SEARCH | URL';

ALTER TABLE report
  MODIFY COLUMN video_id CHAR(11) NULL,
  ADD COLUMN song_snapshot VARCHAR(100) NULL COMMENT '신고 시점의 직접 적은 노래' AFTER nickname_snapshot;
