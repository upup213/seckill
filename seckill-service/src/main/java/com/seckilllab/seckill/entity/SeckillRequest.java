package com.seckilllab.seckill.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 秒杀请求。
 */
@Data
@TableName("seckill_request")
public class SeckillRequest {

    @TableId(value = "request_id", type = IdType.INPUT)
    private String requestId;

    private Long userId;

    private Long activityId;

    private Integer quantity;

    private Integer status;

    private String orderNo;

    private String failCode;

    private String failMsg;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
