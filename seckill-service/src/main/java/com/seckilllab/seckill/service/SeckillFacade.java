package com.seckilllab.seckill.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.experiment.ExperimentConfigHolder;
import com.seckilllab.common.experiment.SeckillMode;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.seckill.api.SeckillService;
import com.seckilllab.seckill.api.dto.SeckillRequestView;
import com.seckilllab.seckill.api.dto.SeckillSubmitResult;
import com.seckilllab.seckill.entity.SeckillActivity;
import com.seckilllab.seckill.entity.SeckillRequest;
import com.seckilllab.seckill.entity.SeckillStock;
import com.seckilllab.seckill.mapper.SeckillActivityMapper;
import com.seckilllab.seckill.mapper.SeckillRequestMapper;
import com.seckilllab.seckill.mapper.SeckillStockMapper;
import jakarta.annotation.Resource;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;

/**
 * 秒杀服务门面，按实验配置选择同步/异步策略。
 */
@Service
@Primary
public class SeckillFacade implements SeckillService {

    private final ExperimentConfigHolder holder;
    private final SyncSeckillService syncSeckillService;
    private final AsyncSeckillService asyncSeckillService;
    private final SeckillRequestMapper seckillRequestMapper;
    private final SeckillActivityMapper seckillActivityMapper;
    private final SeckillStockMapper seckillStockMapper;

    @Resource
    private SeckillRedisService seckillRedisService;

    @Resource
    private Clock clock;

    @Resource
    private ZoneId appZone;


    public SeckillFacade(ExperimentConfigHolder holder,
                         SyncSeckillService syncSeckillService,
                         AsyncSeckillService asyncSeckillService,
                         SeckillRequestMapper seckillRequestMapper,
                         SeckillActivityMapper seckillActivityMapper,
                         SeckillStockMapper seckillStockMapper) {
        this.holder = holder;
        this.syncSeckillService = syncSeckillService;
        this.asyncSeckillService = asyncSeckillService;
        this.seckillRequestMapper = seckillRequestMapper;
        this.seckillActivityMapper = seckillActivityMapper;
        this.seckillStockMapper = seckillStockMapper;
    }

    @Override
    public SeckillSubmitResult submit(long userId, long activityId, int quantity, String requestId) {
        SeckillMode mode = holder.current().getMode();
        if (mode == SeckillMode.SYNC) {
            return syncSeckillService.submit(userId, activityId, quantity, requestId);
        }
        return asyncSeckillService.submit(userId, activityId, quantity, requestId);
    }

    @Override
    public SeckillRequestView queryRequest(long userId, String requestId) {
        SeckillRequest request = seckillRequestMapper.selectById(requestId);
        if (request == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "秒杀请求不存在");
        }
        if (request.getUserId() == null || request.getUserId() != userId) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查询他人请求");
        }
        SeckillRequestView view = new SeckillRequestView();
        view.setRequestId(request.getRequestId());
        view.setUserId(request.getUserId());
        view.setActivityId(request.getActivityId());
        view.setQuantity(request.getQuantity());
        view.setStatus(request.getStatus());
        view.setOrderNo(request.getOrderNo());
        view.setFailCode(request.getFailCode());
        view.setFailMessage(request.getFailMsg());
        view.setCreatedAt(request.getCreatedAt());
        view.setUpdatedAt(request.getUpdatedAt());
        return view;
    }

    @Override
    public void preheat(long activityId) {
        SeckillActivity seckillActivity = seckillActivityMapper.selectById(activityId);

        if(seckillActivity==null){
            throw new BizException(ErrorCode.ACTIVITY_NOT_FOUND);
        }

        SeckillStock seckillStock = seckillStockMapper.selectOne(new LambdaQueryWrapper<SeckillStock>().eq(SeckillStock::getActivityId, activityId));
        if(seckillStock==null){
            throw new BizException(ErrorCode.ACTIVITY_NOT_FOUND,"活动未初始化");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        if(seckillActivity.getStatus().equals(2)||now.isAfter(seckillActivity.getEndAt())){
            throw new BizException(ErrorCode.ACTIVITY_UNAVAILABLE);
        }

        if (seckillRequestMapper.existsPendingByActivity(activityId) != null) {
            throw new BizException(ErrorCode.CONFLICT, "存在在途请求，拒绝预热");
        }

        //放进redis
        Map<String, String> metaValue = Map.of(
                "limitPerUser", String.valueOf(seckillActivity.getLimitPerUser()),
                "startAt", String.valueOf(seckillActivity.getStartAt().atZone(appZone).toEpochSecond()),
                "endAt", String.valueOf(seckillActivity.getEndAt().atZone(appZone).toEpochSecond())
        );

        Instant expireAt = seckillActivity.getEndAt().plusHours(1).atZone(appZone).toInstant();

        try {
            seckillRedisService.preheat(activityId, metaValue, seckillStock.getAvailable(), expireAt);
        } catch (Exception e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "预热活动库存失败");
        }
    }
}
