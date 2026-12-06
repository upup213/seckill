package com.seckilllab.common.fault;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 故障注入开关的启动默认值。
 */
@Data
@ConfigurationProperties(prefix = "fault")
public class FaultProperties {

    private boolean enabled;
    private boolean redisDown;
    private boolean dbSlow;
    private boolean mqSendFail;
    private boolean mqConsumeError;
    private boolean orderCreateFail;
    private boolean orderCreateSlow;
    private boolean payCallbackRepeat;
    private boolean payCallbackDelay;
    private boolean payCallbackTamper;
    private boolean gatewayTimeout;
}
