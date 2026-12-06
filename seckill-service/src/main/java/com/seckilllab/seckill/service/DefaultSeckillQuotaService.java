package com.seckilllab.seckill.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.seckill.api.SeckillQuotaService;
import com.seckilllab.seckill.entity.SeckillActivity;
import com.seckilllab.seckill.entity.SeckillUserQuota;
import com.seckilllab.seckill.mapper.SeckillActivityMapper;
import com.seckilllab.seckill.mapper.SeckillUserQuotaMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 退款额度回补与对账校准：DB 与事务同生共死，Redis 只在提交后回补。
 */
@Service
public class DefaultSeckillQuotaService implements SeckillQuotaService {

    @Resource
    private SeckillUserQuotaMapper seckillUserQuotaMapper;
    @Resource
    private SeckillActivityMapper seckillActivityMapper;
    @Resource
    private SeckillRedisService seckillRedisService;
    @Resource
    private ZoneId appZone;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean restoreQuota(long userId, long activityId, int quantity) {
        int rows = seckillUserQuotaMapper.restoreQuota(userId, activityId, quantity);
        if (rows == 0) {
            return false;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    seckillRedisService.restoreQuotaOnRefund(activityId, userId, quantity);
                }
            });
        } else {
            seckillRedisService.restoreQuotaOnRefund(activityId, userId, quantity);
        }
        return true;
    }

    @Override
    public void rebuildCache(long activityId) {
        SeckillActivity activity = seckillActivityMapper.selectById(activityId);
        if (activity == null) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_FOUND);
        }
        List<SeckillUserQuota> quotas = seckillUserQuotaMapper.selectList(
                new LambdaQueryWrapper<SeckillUserQuota>()
                        .eq(SeckillUserQuota::getActivityId, activityId));
        Map<String, String> fields = new LinkedHashMap<>();
        for (SeckillUserQuota quota : quotas) {
            fields.put(String.valueOf(quota.getUserId()), String.valueOf(quota.getBought()));
        }
        Instant expireAt = activity.getEndAt().plusHours(1).atZone(appZone).toInstant();
        seckillRedisService.rebuildQuota(activityId, fields, expireAt);
    }
}
