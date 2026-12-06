package com.seckilllab.bootstrap.controller.dto;

import lombok.Data;

/**
 * Mock 渠道回调投递参数。
 */
@Data
public class MockNotifyRequest {

    private int times = 1;

    private long intervalMillis = 0L;

    private boolean tamperSign = false;

    private boolean tamperAmount = false;
}
