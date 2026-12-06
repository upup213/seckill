package com.seckilllab.pay.channel;

/**
 * 支付渠道侧的支付状态，仅用于主动查单补偿判断。
 */
public enum GatewayStatus {

    PAYING,
    SUCCESS,
    REFUNDED,
    UNKNOWN
}
