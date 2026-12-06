package com.seckilllab.seckill.service;

import com.seckilllab.common.fault.FaultInjector;
import com.seckilllab.common.metrics.SeckillMetrics;
import com.seckilllab.common.redis.RedisEnum;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 秒杀 Redis 动作收敛层：只负责 key 构造与 Redis 读写，不含业务判断。
 * 约束：预扣必须在 DB 事务之外调用；回补必须在事务提交或回滚之后调用。
 * 统一使用 StringRedisTemplate，避免 JSON 序列化破坏 Lua 的 tonumber / HINCRBY。
 */
@Slf4j
@Service
public class SeckillRedisService {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private RedisScript<Long> preDedScript;
    @Resource
    private Clock clock;
    @Resource
    private FaultInjector faultInjector;
    @Resource
    private SeckillMetrics seckillMetrics;

    public String stockKey(long activityId) {
        return String.format(RedisEnum.SK_STOCK_KEY.getKey(), activityId);
    }

    public String quotaKey(long activityId) {
        return String.format(RedisEnum.SK_QUOTA_KEY.getKey(), activityId);
    }

    public String metaKey(long activityId) {
        return String.format(RedisEnum.SK_META_KEY.getKey(), activityId);
    }

    public String reqKey(long activityId, String requestId) {
        return String.format(RedisEnum.SK_REQ_KEY.getKey(), activityId, requestId);
    }

    /**
     * Lua 预扣，必须在 DB 事务之外调用。
     * 返回 0 成功 / 1 售罄 / 2 超限购 / 3 未预热或不在活动时间 / 4 重复请求。
     */
    public Long preDeduct(long userId, long activityId, int quantity, String requestId, long requestTtlSeconds) {
        if (faultInjector.enabled("redis.down")) {
            throw new IllegalStateException("fault injected: redis.down");
        }
        List<String> keys = List.of(stockKey(activityId), quotaKey(activityId),
                metaKey(activityId), reqKey(activityId, requestId));
        Timer.Sample sample = seckillMetrics.start();
        try {
            return stringRedisTemplate.execute(preDedScript, keys,
                    String.valueOf(userId),
                    String.valueOf(quantity),
                    String.valueOf(clock.instant().getEpochSecond()),
                    String.valueOf(requestTtlSeconds));
        } finally {
            seckillMetrics.stopLua(sample);
        }
    }

    /**
     * Redis 中的可售库存，key 不存在或值非法返回 null。
     */
    public Integer available(long activityId) {
        String value = stringRedisTemplate.opsForValue().get(stockKey(activityId));
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 预热写入 meta 与库存，并设置统一过期时间。
     */
    public void preheat(long activityId, Map<String, String> meta, int available, Instant expireAt) {
        String stockKey = stockKey(activityId);
        String metaKey = metaKey(activityId);
        stringRedisTemplate.opsForHash().putAll(metaKey, meta);
        stringRedisTemplate.opsForValue().set(stockKey, String.valueOf(available));
        stringRedisTemplate.expireAt(metaKey, expireAt);
        stringRedisTemplate.expireAt(stockKey, expireAt);
    }

    /**
     * 落库失败后的回补：库存加回、额度减回、释放请求占位；失败只记日志，交给对账修复。
     * 请求占位不存在说明本次没有走 Lua 预扣或已经回补过，直接跳过，保证回补幂等。
     */
    public void compensateDeduct(long userId, long activityId, int quantity, String requestId) {
        try {
            String reqKey = reqKey(activityId, requestId);
            if (!Boolean.TRUE.equals(stringRedisTemplate.hasKey(reqKey))) {
                return;
            }
            if (!Boolean.TRUE.equals(stringRedisTemplate.hasKey(stockKey(activityId)))) {
                // 活动库存 key 已过期，不重建没有 TTL 的 key
                stringRedisTemplate.delete(reqKey);
                return;
            }
            stringRedisTemplate.opsForValue().increment(stockKey(activityId), quantity);
            stringRedisTemplate.opsForHash().increment(
                    quotaKey(activityId), String.valueOf(userId), -quantity);
            stringRedisTemplate.delete(reqKey);
        } catch (Exception e) {
            log.error("预扣回补 Redis 失败，需对账修复 activityId={} userId={} requestId={}",
                    activityId, userId, requestId, e);
        }
    }

    /**
     * 对账校准：按 DB 已购记录重建额度 Hash（测试专用，无在途请求时执行）。
     */
    public void rebuildQuota(long activityId, Map<String, String> fields, Instant expireAt) {
        String quotaKey = quotaKey(activityId);
        stringRedisTemplate.delete(quotaKey);
        if (!fields.isEmpty()) {
            stringRedisTemplate.opsForHash().putAll(quotaKey, fields);
        }
        stringRedisTemplate.expireAt(quotaKey, expireAt);
    }

    /**
     * 退款回补额度：只减 Redis 已购数量，库存不回补。
     */
    public void restoreQuotaOnRefund(long activityId, long userId, int quantity) {
        try {
            if (!Boolean.TRUE.equals(stringRedisTemplate.hasKey(stockKey(activityId)))) {
                return;
            }
            stringRedisTemplate.opsForHash().increment(
                    quotaKey(activityId), String.valueOf(userId), -quantity);
        } catch (Exception e) {
            log.error("退款回补 Redis 额度失败，需对账修复 activityId={} userId={}",
                    activityId, userId, e);
        }
    }

    /**
     * 关单回补：库存加回、额度减回；活动 key 已过期则跳过，避免重建没有 TTL 的库存 key。
     */
    public void restoreOnClose(long activityId, long userId, int quantity) {
        try {
            String stockKey = stockKey(activityId);
            if (!Boolean.TRUE.equals(stringRedisTemplate.hasKey(stockKey))) {
                return;
            }
            stringRedisTemplate.opsForValue().increment(stockKey, quantity);
            stringRedisTemplate.opsForHash().increment(
                    quotaKey(activityId), String.valueOf(userId), -quantity);
        } catch (Exception e) {
            log.error("关单回补 Redis 失败，需对账修复 activityId={} userId={}", activityId, userId, e);
        }
    }

    /**
     * 测试重置用：清空全部 sk:* key。生产环境禁止使用 KEYS。
     */
    public boolean clearAllKeys() {
        Set<String> keys = stringRedisTemplate.keys("sk:*");
        if (keys == null || keys.isEmpty()) {
            return false;
        }
        stringRedisTemplate.delete(keys);
        return true;
    }
}
