-- 秒杀交易系统初始数据（可重复执行）
USE seckill;

-- 测试用户：1001 正常，1002 禁用
INSERT INTO user_account (id, username, nickname, status, created_at) VALUES
    (1001, 'alice', '爱丽丝', 0, NOW()),
    (1002, 'bob', '鲍勃', 1, NOW())
ON DUPLICATE KEY UPDATE
    username = VALUES(username),
    nickname = VALUES(nickname),
    status = VALUES(status),
    created_at = VALUES(created_at);

-- 进行中的测试活动
INSERT INTO seckill_activity (id, name, start_at, end_at, status, total, price, limit_per_user, created_at) VALUES
    (1, '秒杀测试活动', DATE_SUB(NOW(), INTERVAL 1 HOUR), DATE_ADD(NOW(), INTERVAL 1 DAY), 1, 1000, 99.00, 2, NOW())
ON DUPLICATE KEY UPDATE
    name = VALUES(name),
    start_at = VALUES(start_at),
    end_at = VALUES(end_at),
    status = VALUES(status),
    total = VALUES(total),
    price = VALUES(price),
    limit_per_user = VALUES(limit_per_user),
    created_at = VALUES(created_at);

-- 活动库存
INSERT INTO seckill_stock (id, activity_id, total, available, sold, updated_at) VALUES
    (1, 1, 1000, 1000, 0, NOW())
ON DUPLICATE KEY UPDATE
    activity_id = VALUES(activity_id),
    total = VALUES(total),
    available = VALUES(available),
    sold = VALUES(sold),
    updated_at = VALUES(updated_at);

-- 用户 1001 在活动 1 的限购额度
INSERT INTO seckill_user_quota (id, activity_id, user_id, bought) VALUES
    (1, 1, 1001, 0)
ON DUPLICATE KEY UPDATE
    activity_id = VALUES(activity_id),
    user_id = VALUES(user_id),
    bought = VALUES(bought);
