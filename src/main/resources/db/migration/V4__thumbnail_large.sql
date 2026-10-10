-- 카드에 넣을 큰 썸네일(videos.list 가 maxres 를 줄 때만). 다른 영상 정보와 같이 30일 안에 갱신하거나 지운다.
ALTER TABLE letter
  ADD COLUMN thumbnail_large_url VARCHAR(300) NULL COMMENT 'API가 준 maxres 썸네일 URL(없으면 NULL)' AFTER thumbnail_url;
