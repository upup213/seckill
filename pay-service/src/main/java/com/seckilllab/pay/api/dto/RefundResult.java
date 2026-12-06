package com.seckilllab.pay.api.dto;

import lombok.Data;

/**
 * 退款结果。
 */
@Data
public class RefundResult {

    private String refundNo;

    private String payNo;

    private Integer status;
}
