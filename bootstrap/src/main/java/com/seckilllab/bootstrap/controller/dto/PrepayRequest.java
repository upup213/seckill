package com.seckilllab.bootstrap.controller.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 预支付请求。
 */
@Data
public class PrepayRequest {

    @NotBlank
    private String orderNo;
}
