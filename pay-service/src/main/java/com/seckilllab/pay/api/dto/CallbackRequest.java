package com.seckilllab.pay.api.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 支付回调请求。
 */
@Data
public class CallbackRequest {

    private String payNo;

    private BigDecimal amount;

    private String callbackNo;

    private String sign;

    private String tradeStatus;
}
