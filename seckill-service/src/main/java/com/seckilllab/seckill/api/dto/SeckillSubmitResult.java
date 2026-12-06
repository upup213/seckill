package com.seckilllab.seckill.api.dto;

import lombok.Data;

/**
 * 秒杀提交结果。
 */
@Data
public class SeckillSubmitResult {

    private String requestId;

    private String orderNo;

    private Integer status;

    private String failCode;

    private String failMessage;
}
