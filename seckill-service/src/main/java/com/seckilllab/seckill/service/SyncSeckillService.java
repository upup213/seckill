package com.seckilllab.seckill.service;

import com.seckilllab.common.config.SeckillProperties;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.experiment.ExperimentConfigHolder;
import com.seckilllab.common.metrics.SeckillMetrics;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.seckill.api.SeckillSubmitService;
import com.seckilllab.seckill.api.dto.SeckillSubmitResult;
import com.seckilllab.seckill.entity.SeckillActivity;
import com.seckilllab.seckill.mapper.SeckillActivityMapper;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.Resource;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 同步落单实现。
 */
@Service("syncSeckillService")
public class SyncSeckillService implements SeckillSubmitService {

    private static final int DEADLOCK_RETRIES = 3;

    @Resource
    private SeckillActivityMapper seckillActivityMapper;
    @Resource
    private SyncSubmitTxService syncSubmitTxService;
    @Resource
    private SeckillRedisService seckillRedisService;
    @Resource
    private SeckillProperties seckillProperties;
    @Resource
    private Clock clock;
    @Resource
    private ExperimentConfigHolder experimentConfigHolder;
    @Resource
    private SeckillMetrics seckillMetrics;


    @Override
    public SeckillSubmitResult submit(long userId, long activityId, int quantity, String requestId) {
        if (quantity <= 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "购买数量必须大于 0");
        }

        // precheck 关闭时不走 Redis，直接把 DB 条件扣减当作唯一判定（压测对照组）
        if (!experimentConfigHolder.current().isPrecheckEnabled()) {
            return submitDirectlyToDb(userId, activityId, quantity, requestId);
        }

        long ttlSeconds = seckillProperties.getRequest().getRequestTtl().getSeconds();
        Long result = seckillRedisService.preDeduct(userId, activityId, quantity, requestId, ttlSeconds);

        if (result == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "秒杀预扣执行失败");
        }
        switch (result.intValue()) {
            case 0 -> {
                try {
                    // 预扣成功，继续落库（走独立的 Bean，事务注解才会生效）
                    return submitDirectlyToDb(userId, activityId, quantity, requestId);
                } catch (RuntimeException e) {
                    // 事务已回滚，这里回补 Redis：库存加回、额度减回、释放请求占位
                    seckillRedisService.compensateDeduct(userId, activityId, quantity, requestId);
                    throw e;
                }
            }
            case 1 -> throw new BizException(ErrorCode.SELL_OUT);
            case 2 -> throw new BizException(ErrorCode.LIMIT_EXCEEDED);
            case 3 -> throw new BizException(ErrorCode.ACTIVITY_UNAVAILABLE);
            case 4 -> throw new BizException(ErrorCode.DUPLICATE_REQUEST);
            default -> throw new BizException(ErrorCode.INTERNAL_ERROR, "未知的预扣结果: " + result);
        }
    }

    /**
     * 同步落库：条件扣库存、占额度、建单、写流水，由 DB 事务保证原子性。
     */
    private SeckillSubmitResult submitDirectlyToDb(long userId, long activityId, int quantity, String requestId) {
        //获取用户限购额度（DB 为准，Redis meta 只做前置拦截）
        SeckillActivity activity = seckillActivityMapper.selectById(activityId);
        if (activity == null) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_FOUND);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        // 未走 Lua 时，活动状态与时间窗口在这里兜底校验
        if (activity.getStatus().equals(2) || now.isBefore(activity.getStartAt()) || now.isAfter(activity.getEndAt())) {
            throw new BizException(ErrorCode.ACTIVITY_UNAVAILABLE);
        }
        // 金额以 DB 价格为准，单位价 * 数量；支付截止时间 = 当前时间 + 关单延迟
        BigDecimal amount = activity.getPrice()
                .multiply(BigDecimal.valueOf(quantity))
                .setScale(2, RoundingMode.HALF_UP);
        LocalDateTime payDeadline = now.plus(experimentConfigHolder.current().getCloseDelay());
        String orderNo = handleDbSubmitWithRetry(userId, activityId, quantity, requestId,
                activity.getLimitPerUser(), amount, payDeadline);

        // sync 模式直接返回订单号，状态 2 = 成功
        SeckillSubmitResult submitResult = new SeckillSubmitResult();
        submitResult.setRequestId(requestId);
        submitResult.setOrderNo(orderNo);
        submitResult.setStatus(2);
        return submitResult;
    }

    /**
     * InnoDB 死锁（1213）只回滚事务、不自动重试；这里在事务外层重试 3 次。
     */
    private String handleDbSubmitWithRetry(long userId, long activityId, int quantity, String requestId,
                                           Integer limitPerUser, BigDecimal amount, LocalDateTime payDeadline) {
        for (int attempt = 0; ; attempt++) {
            Timer.Sample sample = seckillMetrics.start();
            try {
                return syncSubmitTxService.handleDBSubmit(userId, activityId, quantity, requestId,
                        limitPerUser, amount, payDeadline);
            } catch (DeadlockLoserDataAccessException e) {
                if (attempt >= DEADLOCK_RETRIES - 1) {
                    throw e;
                }
                sleepBackoff(attempt);
            } finally {
                seckillMetrics.stopDbTx(sample);
            }
        }
    }

    private void sleepBackoff(int attempt) {
        try {
            Thread.sleep(5L * (attempt + 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("死锁重试被中断", e);
        }
    }
}
