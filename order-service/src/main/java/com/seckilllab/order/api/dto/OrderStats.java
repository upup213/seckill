package com.seckilllab.order.api.dto;

import lombok.Data;

/**
 * 按活动维度的订单统计，用于四方对账。
 */
@Data
public class OrderStats {

    private long totalCount;

    private long totalQuantity;

    /**
     * 曾支付成功的订单数量（1已支付 / 2已发货 / 3已完成 / 5退款中 / 6已退款）。
     */
    private long paidQuantity;

    /**
     * 已关闭订单数量（4已关闭）。
     */
    private long closedQuantity;
}
