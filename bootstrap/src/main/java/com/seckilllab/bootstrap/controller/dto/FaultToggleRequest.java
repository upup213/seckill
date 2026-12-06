package com.seckilllab.bootstrap.controller.dto;

import lombok.Data;

/**
 * 故障开关请求。
 */
@Data
public class FaultToggleRequest {

    private String name;

    private Boolean enabled;
}
