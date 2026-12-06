package com.seckilllab.bootstrap.controller.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 退款请求。
 */
@Data
public class RefundRequest {

    @NotBlank
    private String payNo;
}
