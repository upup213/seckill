package com.seckilllab.pay.api.dto;

import lombok.Data;

import java.util.Map;

/**
 * 四方对账报告。
 */
@Data
public class ReconcileReport {

    private long activityId;

    private Integer redisAvailable;

    private Integer dbAvailable;

    private Integer dbTotal;

    private Integer dbSold;

    private long orderCount;

    private long orderQuantity;

    private long paidQuantity;

    private long closedQuantity;

    private long preDecrCount;

    private long preDecrQty;

    private long rollbackCount;

    private long rollbackQty;

    private long confirmCount;

    private long confirmQty;

    private long pendingRequestCount;

    private long pendingRequestQuantity;

    private boolean precheckEnabled;

    private Map<String, Long> differences;

    private boolean consistent;

    /**
     * 是否满足开始压测的闸门：四方一致且没有在途请求。
     */
    private boolean readyForStress;

    private String note;
}
