package com.seckilllab.order.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 秒杀订单。
 */
@Data
@TableName("seckill_order")
public class SeckillOrder {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String orderNo;

    private String requestId;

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
