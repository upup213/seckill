package com.seckilllab.pay.api.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 预支付结果（Mock 支付网关）。
 */
@Data
public class PrepayResult {

    private String payNo;

    private String orderNo;

    private BigDecimal amount;

    private Integer status;

    private Map<String, String> mockParams;
}
