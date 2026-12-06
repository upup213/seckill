package com.seckilllab.seckill.api;

/**
 * 支付成功后的库存成交确认（写 CONFIRM 流水，不改变库存数量）。
 */
public interface StockConfirmService {

    void confirm(String orderNo, long activityId, long userId, int quantity);
}
