-- 서버 MySQL에서 root로 한 번 실행한다. 비밀번호는 본인이 넣는다(이 파일에 적지 않는다).
--   sudo mysql < db-init.sql   (실행 전 <비밀번호> 를 바꾼 사본으로)
CREATE DATABASE IF NOT EXISTS musicletter CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER IF NOT EXISTS 'musicletter'@'localhost' IDENTIFIED BY '<비밀번호>';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, DROP, REFERENCES ON musicletter.* TO 'musicletter'@'localhost';
FLUSH PRIVILEGES;
