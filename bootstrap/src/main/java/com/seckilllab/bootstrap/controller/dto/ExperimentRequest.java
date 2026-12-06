package com.seckilllab.bootstrap.controller.dto;

import lombok.Data;

/**
 * 实验配置请求。
 */
@Data
public class ExperimentRequest {

    private String mode;

    private Boolean precheckEnabled;

    private String closeDelay;
}
