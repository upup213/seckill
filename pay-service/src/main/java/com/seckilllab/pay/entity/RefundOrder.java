package com.seckilllab.pay.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 退款单。
 */
@Data
@TableName("refund_order")
public class RefundOrder {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String refundNo;

    private String payNo;

    private String orderNo;

    private BigDecimal amount;

    private Integer status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
