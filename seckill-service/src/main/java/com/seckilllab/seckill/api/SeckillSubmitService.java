package com.seckilllab.seckill.api;

import com.seckilllab.seckill.api.dto.SeckillSubmitResult;

/**
 * 秒杀落单能力。
 */
public interface SeckillSubmitService {

    SeckillSubmitResult submit(long userId, long activityId, int quantity, String requestId);
}
