package com.seckilllab.seckill.api;

import com.seckilllab.seckill.api.dto.StockSnapshot;

/**
 * 库存查询能力。
 */
public interface StockQueryService {

    StockSnapshot stock(long activityId);

    long countOps(long activityId, String opType);

    /**
     * 按操作类型汇总流水数量。
     */
    long sumOps(long activityId, String opType);

    long countPendingRequests(long activityId);

    /**
     * 排队中/建单中请求的购买数量之和。
     */
    long sumPendingRequestQuantity(long activityId);
}
