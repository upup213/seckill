package com.seckilllab.seckill.service;

import com.seckilllab.common.config.SeckillProperties;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.experiment.ExperimentConfigHolder;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.seckill.api.SeckillSubmitService;
import com.seckilllab.seckill.api.dto.SeckillSubmitResult;
import com.seckilllab.seckill.entity.SeckillRequest;
import com.seckilllab.seckill.mapper.SeckillRequestMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 异步落单实现：请求线程只做 Redis 预扣、请求落库与 MQ 投递，建单交给消费者。
 */
@Slf4j
@Service("asyncSeckillService")
public class AsyncSeckillService implements SeckillSubmitService {

    private static final String FAIL_CODE_MQ = "MQ_UNAVAILABLE";

    @Resource
    private SeckillRedisService seckillRedisService;
    @Resource
    private SeckillRequestMapper seckillRequestMapper;
    @Resource
    private SeckillRequestStateService requestStateService;
    @Resource
    private AsyncOrderMessagePublisher messagePublisher;
    @Resource
    private SeckillProperties seckillProperties;
    @Resource
    private ExperimentConfigHolder experimentConfigHolder;
    @Resource
    private Clock clock;

    @Override
    public SeckillSubmitResult submit(long userId, long activityId, int quantity, String requestId) {
        if (quantity <= 0) {
            throw new BizException(ErrorCode.PARAM_INVALID, "购买数量必须大于 0");
        }
        boolean precheck = experimentConfigHolder.current().isPrecheckEnabled();
        if (precheck && !preDeduct(userId, activityId, quantity, requestId)) {
            return existingResult(requestId, userId);
        }

        SeckillRequest request = new SeckillRequest();
        request.setRequestId(requestId);
        request.setUserId(userId);
        request.setActivityId(activityId);
        request.setQuantity(quantity);
        request.setStatus(0);
        LocalDateTime now = LocalDateTime.now(clock);
        request.setCreatedAt(now);
        request.setUpdatedAt(now);
        try {
            seckillRequestMapper.insert(request);
        } catch (DuplicateKeyException e) {
            // 同 requestId 已有请求：回补本次多扣的 Redis，再返回已记录的结果
            if (precheck) {
                seckillRedisService.compensateDeduct(userId, activityId, quantity, requestId);
            }
            return existingResult(requestId, userId);
        } catch (RuntimeException e) {
            if (precheck) {
                seckillRedisService.compensateDeduct(userId, activityId, quantity, requestId);
            }
            throw e;
        }

        if (!messagePublisher.publish(requestId)) {
            // 消息可能没进队列也可能已进队列：先置失败，再回补；晚到的消息认领失败会直接 ACK
            requestStateService.markFailed(requestId, FAIL_CODE_MQ, "建单消息投递失败");
            if (precheck) {
                seckillRedisService.compensateDeduct(userId, activityId, quantity, requestId);
            }
            throw new BizException(ErrorCode.MQ_UNAVAILABLE, "建单消息投递失败，请更换 requestId 重试");
        }

        SeckillSubmitResult result = new SeckillSubmitResult();
        result.setRequestId(requestId);
        result.setStatus(0);
        return result;
    }

    /**
     * Lua 预扣；返回 false 表示 requestId 重复，应直接返回已有结果。
     */
    private boolean preDeduct(long userId, long activityId, int quantity, String requestId) {
        long ttlSeconds = seckillProperties.getRequest().getRequestTtl().getSeconds();
        Long result = seckillRedisService.preDeduct(userId, activityId, quantity, requestId, ttlSeconds);
        if (result == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "秒杀预扣执行失败");
        }
        switch (result.intValue()) {
            case 0 -> {
                return true;
            }
            case 1 -> throw new BizException(ErrorCode.SELL_OUT);
            case 2 -> throw new BizException(ErrorCode.LIMIT_EXCEEDED);
            case 3 -> throw new BizException(ErrorCode.ACTIVITY_UNAVAILABLE);
            case 4 -> {
                return false;
            }
            default -> throw new BizException(ErrorCode.INTERNAL_ERROR, "未知的预扣结果: " + result);
        }
    }

    /**
     * 重复 requestId 返回已记录结果；请求尚未落库（极小窗口）时按排队中返回。
     */
    private SeckillSubmitResult existingResult(String requestId, long userId) {
        SeckillRequest existing = seckillRequestMapper.selectById(requestId);
        SeckillSubmitResult result = new SeckillSubmitResult();
        result.setRequestId(requestId);
        if (existing == null) {
            result.setStatus(0);
            return result;
        }
        if (existing.getUserId() == null || existing.getUserId() != userId) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权复用他人请求");
        }
        result.setStatus(existing.getStatus());
        result.setOrderNo(existing.getOrderNo());
        result.setFailCode(existing.getFailCode());
        result.setFailMessage(existing.getFailMsg());
        return result;
    }
}
