-- V9 (2026-11-08): 신고만으로 공개를 멈추지 않고 운영자가 정하게 바꾸면서 쓰지 않게 된 V6 의 '검토 중' 칸을 지운다.
-- 세 번째 단계다: 칸을 쓰지 않는 판(fix/launch-hardening)이 먼저 배포된 뒤에만 넣는다. 그래서 슬롯을 바꾸는 동안 도는
-- 옛 슬롯과 deploy.sh rollback 이 돌아갈 판은 이 칸을 모른다.
ALTER TABLE letter
  DROP COLUMN review_hold_at,
  ALGORITHM=INSTANT;
