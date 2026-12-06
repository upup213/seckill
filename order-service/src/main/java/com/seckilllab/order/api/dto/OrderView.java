package com.seckilllab.order.api.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 订单视图。
 */
@Data
public class OrderView {

    private String orderNo;

    private Long userId;

    private Long activityId;

    private Integer quantity;

    private BigDecimal amount;

    private Integer status;

    private LocalDateTime payDeadline;

    private LocalDateTime paidTime;

    private LocalDateTime closeTime;

    private LocalDateTime createdAt;
}
