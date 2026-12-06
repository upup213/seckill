package com.seckilllab.pay.api.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 支付单视图。
 */
@Data
public class PayView {

    private String payNo;

    private String orderNo;

    private BigDecimal amount;

    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
