-- 压测用户：1003 ~ 2002，共 1000 个正常用户
-- 使用 MySQL 8 递归 CTE 生成；可重复执行
USE seckill;

INSERT INTO user_account (id, username, nickname, status, created_at)
WITH RECURSIVE seq(n) AS (
    SELECT 1003
    UNION ALL
    SELECT n + 1 FROM seq WHERE n < 2002
)
SELECT n, CONCAT('load', n), CONCAT('压测用户', n), 0, NOW() FROM seq
ON DUPLICATE KEY UPDATE
    status = 0,
    nickname = VALUES(nickname);
