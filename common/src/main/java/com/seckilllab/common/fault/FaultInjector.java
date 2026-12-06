package com.seckilllab.common.fault;

import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.result.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 运行期故障开关，以 AtomicBoolean 为准。
 */
@Component
public class FaultInjector {

    public static final List<String> SWITCHES = List.of(
            "redis.down",
            "db.slow",
            "mq.send.fail",
            "mq.consume.error",
            "order.create.fail",
            "order.create.slow",
            "pay.callback.repeat",
            "pay.callback.delay",
            "pay.callback.tamper",
            "gateway.timeout"
    );

    private final FaultProperties props;
    private final Map<String, AtomicBoolean> switches = new LinkedHashMap<>();

    public FaultInjector(FaultProperties props) {
        this.props = props;
        for (String name : SWITCHES) {
            switches.put(name, new AtomicBoolean(false));
        }
        syncFromProps();
    }

    public boolean enabled(String name) {
        if (!props.isEnabled()) {
            return false;
        }
        AtomicBoolean flag = switches.get(name);
        return flag != null && flag.get();
    }

    public Map<String, Boolean> snapshot() {
        Map<String, Boolean> snapshot = new LinkedHashMap<>();
        switches.forEach((name, flag) -> snapshot.put(name, flag.get()));
        return snapshot;
    }

    public void set(String name, boolean value) {
        AtomicBoolean flag = switches.get(name);
        if (flag == null) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "未知故障开关: " + name + "，合法值: " + SWITCHES);
        }
        flag.set(value);
    }

    public void reset() {
        switches.values().forEach(flag -> flag.set(false));
    }

    private void syncFromProps() {
        apply("redis.down", props.isRedisDown());
        apply("db.slow", props.isDbSlow());
        apply("mq.send.fail", props.isMqSendFail());
        apply("mq.consume.error", props.isMqConsumeError());
        apply("order.create.fail", props.isOrderCreateFail());
        apply("order.create.slow", props.isOrderCreateSlow());
        apply("pay.callback.repeat", props.isPayCallbackRepeat());
        apply("pay.callback.delay", props.isPayCallbackDelay());
        apply("pay.callback.tamper", props.isPayCallbackTamper());
        apply("gateway.timeout", props.isGatewayTimeout());
    }

    private void apply(String name, boolean value) {
        if (value) {
            switches.get(name).set(true);
        }
    }
}
