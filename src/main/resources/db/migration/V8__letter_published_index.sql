-- V8 (2026-11-06): 공개 목록(박스·상태로 찾아 published_at, id 역순)을 정렬 없이 읽는 인덱스. id 는 InnoDB 가 인덱스 끝에 붙인다.
-- 이전 판은 이 인덱스를 몰라도 그대로 돈다. 온라인으로 만들어 그동안 읽기·쓰기를 막지 않는다.
ALTER TABLE letter
  ADD INDEX ix_letter_box_status_published (box_id, status, published_at),
  ALGORITHM=INPLACE, LOCK=NONE;
