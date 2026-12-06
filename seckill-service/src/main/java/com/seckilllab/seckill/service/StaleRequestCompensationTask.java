package com.seckilllab.seckill.service;

import com.seckilllab.common.config.SeckillProperties;
import com.seckilllab.seckill.entity.SeckillRequest;
import com.seckilllab.seckill.mapper.SeckillRequestMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 补偿任务：长时间停留在排队中/建单中的请求置失败并回补 Redis。
 */
@Slf4j
@Component
public class StaleRequestCompensationTask {

    private static final int BATCH_SIZE = 100;
    private static final String FAIL_CODE = "COMPENSATE_TIMEOUT";

    private final SeckillRequestMapper seckillRequestMapper;
    private final SeckillRequestStateService requestStateService;
    private final SeckillRedisService seckillRedisService;
    private final SeckillProperties seckillProperties;
    private final Clock clock;

    public StaleRequestCompensationTask(SeckillRequestMapper seckillRequestMapper,
                                        SeckillRequestStateService requestStateService,
                                        SeckillRedisService seckillRedisService,
                                        SeckillProperties seckillProperties,
                                        Clock clock) {
        this.seckillRequestMapper = seckillRequestMapper;
        this.requestStateService = requestStateService;
        this.seckillRedisService = seckillRedisService;
        this.seckillProperties = seckillProperties;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 30000L, initialDelay = 30000L)
    public void compensate() {
        LocalDateTime before = LocalDateTime.now(clock)
                .minusSeconds(seckillProperties.getRequest().getStaleSeconds());
        List<SeckillRequest> stale = seckillRequestMapper.selectStale(before, BATCH_SIZE);
        for (SeckillRequest request : stale) {
            boolean marked = requestStateService.markFailed(request.getRequestId(), FAIL_CODE,
                    "请求长时间未完成，补偿任务置失败");
            if (!marked) {
                continue;
            }
            seckillRedisService.compensateDeduct(request.getUserId(), request.getActivityId(),
                    request.getQuantity(), request.getRequestId());
            log.warn("补偿任务置失败 requestId={} activityId={} userId={}", request.getRequestId(),
                    request.getActivityId(), request.getUserId());
        }
    }
}
