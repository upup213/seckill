package com.seckilllab.bootstrap.it;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.DockerClientFactory;

/**
 * Docker 不可用时跳过整组接口自动化，避免在无容器环境误报失败。
 *
 * <p>条件在 Spring 上下文创建之前求值，因此静态容器字段不会被初始化。</p>
 */
public class DockerAvailableCondition implements ExecutionCondition {

    private static final ConditionEvaluationResult ENABLED =
            ConditionEvaluationResult.enabled("Docker 可用");

    private static final ConditionEvaluationResult DISABLED =
            ConditionEvaluationResult.disabled("Docker 不可用，跳过接口自动化");

    private static volatile Boolean available;

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        if (available == null) {
            try {
                available = DockerClientFactory.instance().isDockerAvailable();
            } catch (Throwable t) {
                available = false;
            }
        }
        return Boolean.TRUE.equals(available) ? ENABLED : DISABLED;
    }
}
