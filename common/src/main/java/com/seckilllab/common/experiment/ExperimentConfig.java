package com.seckilllab.common.experiment;

import com.seckilllab.common.config.SeckillProperties;
import lombok.AllArgsConstructor;
import lombok.Data;

import java.time.Duration;

/**
 * 运行期实验配置快照。
 */
@Data
@AllArgsConstructor
public class ExperimentConfig {

    private SeckillMode mode;
    private boolean precheckEnabled;
    private Duration closeDelay;

    public static ExperimentConfig from(SeckillProperties p) {
        return new ExperimentConfig(p.getMode(), p.getPrecheck().isEnabled(), p.getCloseDelay());
    }
}
