-- 직접 적는 노래를 제목과 가수 두 칸으로 나눈다(2026-10-05).
ALTER TABLE letter
  CHANGE COLUMN song_text song_title VARCHAR(100) NULL COMMENT '직접 적은 노래 제목(영상 편지는 NULL)',
  ADD COLUMN song_artist VARCHAR(100) NULL COMMENT '직접 적은 가수(선택)' AFTER song_title;

-- V2 때 한 칸에 "가수 - 제목"으로 적힌 편지는 두 칸으로 나눈다(왼쪽부터 차례로 계산된다).
UPDATE letter
   SET song_artist = TRIM(SUBSTRING_INDEX(song_title, ' - ', 1)),
       song_title  = TRIM(SUBSTRING(song_title, LOCATE(' - ', song_title) + 3))
 WHERE song_title LIKE '% - %';

-- 신고 스냅샷은 "제목 · 가수"로 남긴다(60 + 3 + 40자).
ALTER TABLE report
  MODIFY COLUMN song_snapshot VARCHAR(150) NULL COMMENT '신고 시점의 직접 적은 노래(제목 · 가수)';
