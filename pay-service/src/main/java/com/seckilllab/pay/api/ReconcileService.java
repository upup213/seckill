package com.seckilllab.pay.api;

import com.seckilllab.pay.api.dto.ReconcileReport;

/**
 * 对账服务。
 */
public interface ReconcileService {

    ReconcileReport reconcile(long activityId);

    /**
     * 测试用校准：按 DB 重建 Redis 库存与额度后重新对账。
     */
    ReconcileReport repair(long activityId);
}
