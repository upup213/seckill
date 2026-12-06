package com.seckilllab.common.experiment;

import com.seckilllab.common.config.SeckillProperties;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.result.ErrorCode;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 运行期实验配置持有者。
 */
@Component
public class ExperimentConfigHolder {

    private final AtomicReference<ExperimentConfig> configRef;

    public ExperimentConfigHolder(SeckillProperties props) {
        this.configRef = new AtomicReference<>(ExperimentConfig.from(props));
    }

    public ExperimentConfig current() {
        return configRef.get();
    }

    public void update(ExperimentConfig config) {
        if (config == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "实验配置不能为空");
        }
        if (config.getMode() == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "mode 不能为空");
        }
        Duration closeDelay = config.getCloseDelay();
        if (closeDelay == null || closeDelay.isZero() || closeDelay.isNegative()) {
            throw new BizException(ErrorCode.PARAM_INVALID, "closeDelay 必须为正数");
        }
        configRef.set(config);
    }
}
