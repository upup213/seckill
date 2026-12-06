package com.seckilllab.pay.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 支付单。
 */
@Data
@TableName("payment_order")
public class PaymentOrder {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String payNo;

    private String orderNo;

    private BigDecimal amount;

    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
