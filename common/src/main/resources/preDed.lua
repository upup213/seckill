-- 秒杀预扣（同步/异步共用）
-- KEYS[1] = sk:{activityId}:stock
-- KEYS[2] = sk:{activityId}:quota
-- KEYS[3] = sk:{activityId}:meta
-- KEYS[4] = sk:{activityId}:req:{requestId}
-- ARGV[1] = userId
-- ARGV[2] = quantity
-- ARGV[3] = nowEpochSeconds
-- ARGV[4] = requestTtlSeconds
-- 返回：0 成功 1 售罄 2 超限购 3 未预热/不在活动时间 4 重复请求

-- 1. 元数据自校验：不依赖 Java 传参，meta 是唯一事实来源
local limitStr = redis.call('hget', KEYS[3], 'limitPerUser')
local startStr = redis.call('hget', KEYS[3], 'startAt')
local endStr = redis.call('hget', KEYS[3], 'endAt')
if not limitStr or not startStr or not endStr then
    return 3
end

local now = tonumber(ARGV[3])
if now < tonumber(startStr) or now > tonumber(endStr) then
    return 3
end

-- 2. 请求占位（幂等），后续任何失败都要释放
local claimed = redis.call('set', KEYS[4], '1', 'NX', 'EX', tonumber(ARGV[4]))
if not claimed then
    return 4
end

-- 3. 库存
local stock = tonumber(redis.call('get', KEYS[1]) or '-1')
if stock < 0 then
    redis.call('del', KEYS[4])
    return 3
end
if stock < tonumber(ARGV[2]) then
    redis.call('del', KEYS[4])
    return 1
end

-- 4. 用户限购：quota 是 Hash，field=userId，首次购买由 HINCRBY 懒创建
local bought = tonumber(redis.call('hget', KEYS[2], ARGV[1]) or '0')
if bought + tonumber(ARGV[2]) > tonumber(limitStr) then
    redis.call('del', KEYS[4])
    return 2
end

-- 5. 原子扣减
redis.call('decrby', KEYS[1], tonumber(ARGV[2]))
redis.call('hincrby', KEYS[2], ARGV[1], tonumber(ARGV[2]))
return 0
