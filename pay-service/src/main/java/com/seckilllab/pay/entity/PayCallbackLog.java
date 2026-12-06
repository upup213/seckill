package com.seckilllab.pay.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 支付回调日志。
 */
@Data
@TableName("pay_callback_log")
public class PayCallbackLog {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private String callbackNo;

    private String payNo;

    private String raw;

    private Integer result;

    private LocalDateTime createdAt;
}
