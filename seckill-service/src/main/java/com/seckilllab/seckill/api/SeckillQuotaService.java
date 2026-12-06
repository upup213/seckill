package com.seckilllab.seckill.api;

/**
 * 用户限购额度回补能力，供支付退款链路调用。
 */
public interface SeckillQuotaService {

    /**
     * 退款回补额度：DB 已购数量减回，Redis 额度同步减回；库存不回补。
     */
    boolean restoreQuota(long userId, long activityId, int quantity);

    /**
     * 对账校准：按 DB 已购记录重建 Redis 额度 Hash。
     */
    void rebuildCache(long activityId);
}
