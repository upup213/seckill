package com.seckilllab.bootstrap.controller.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 提交秒杀订单请求。
 */
@Data
public class SubmitOrderRequest {

    @NotNull
    private Long activityId;

    @NotNull
    @Min(1)
    private Integer quantity;

    private String requestId;
}
