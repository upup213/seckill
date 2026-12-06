package com.seckilllab.seckill.api.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 秒杀请求视图。
 */
@Data
public class SeckillRequestView {

    private String requestId;

    private Long userId;

    private Long activityId;

    private Integer quantity;

    private Integer status;

    private String orderNo;

    private String failCode;

    private String failMessage;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
