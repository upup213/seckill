package com.seckilllab.pay.channel;

import com.seckilllab.pay.api.dto.CallbackRequest;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 支付渠道适配层：换真实渠道只增加实现，不改订单与库存逻辑。
 */
public interface PayChannel {

    /**
     * 创建支付，返回给客户端的网关参数。
     */
    Map<String, String> createPayment(String payNo, String orderNo, BigDecimal amount);

    /**
     * 主动查单：返回渠道侧支付状态。
     */
    GatewayStatus query(String payNo);

    /**
     * 回调验签。
     */
    boolean verify(CallbackRequest request);

    /**
     * 渠道侧记录支付成功，供查单补偿使用。
     */
    void markPaid(String payNo);

    /**
     * 发起渠道退款；返回 false 表示渠道拒绝或金额不符。
     */
    boolean refund(String refundNo, String payNo, BigDecimal amount);
}
