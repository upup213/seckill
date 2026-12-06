package com.seckilllab.seckill.service;

import com.seckilllab.seckill.mapper.SeckillRequestMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 请求状态置失败：独立事务，避免随建单事务回滚一起消失。
 */
@Service
public class SeckillRequestStateService {

    private final SeckillRequestMapper seckillRequestMapper;
    private final Clock clock;

    public SeckillRequestStateService(SeckillRequestMapper seckillRequestMapper, Clock clock) {
        this.seckillRequestMapper = seckillRequestMapper;
        this.clock = clock;
    }

    /**
     * 只允许排队中/建单中置失败；返回 false 表示请求已成功或已被处理。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public boolean markFailed(String requestId, String failCode, String failMsg) {
        return seckillRequestMapper.markFailed(requestId, failCode, failMsg, LocalDateTime.now(clock)) == 1;
    }
}
