package com.seckilllab.seckill.api;

import com.seckilllab.seckill.api.dto.SeckillRequestView;
import com.seckilllab.seckill.api.dto.SeckillSubmitResult;

/**
 * 秒杀服务门面。
 */
public interface SeckillService {

    SeckillSubmitResult submit(long userId, long activityId, int quantity, String requestId);

    SeckillRequestView queryRequest(long userId, String requestId);

    void preheat(long activityId);
}
