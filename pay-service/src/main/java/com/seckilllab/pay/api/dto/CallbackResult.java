package com.seckilllab.pay.api.dto;

import lombok.Data;

/**
 * 支付回调结果。
 */
@Data
public class CallbackResult {

    private int result;

    private String message;

    private boolean duplicate;
}
