package com.seckilllab.seckill.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.experiment.ExperimentConfigHolder;
import com.seckilllab.common.fault.FaultInjector;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.order.api.OrderService;
import com.seckilllab.seckill.entity.SeckillActivity;
import com.seckilllab.seckill.entity.SeckillRequest;
import com.seckilllab.seckill.entity.SeckillStock;
import com.seckilllab.seckill.entity.SeckillUserQuota;
import com.seckilllab.seckill.entity.StockOpLog;
import com.seckilllab.seckill.mapper.SeckillActivityMapper;
import com.seckilllab.seckill.mapper.SeckillRequestMapper;
import com.seckilllab.seckill.mapper.SeckillStockMapper;
import com.seckilllab.seckill.mapper.SeckillUserQuotaMapper;
import com.seckilllab.seckill.mapper.StockOpLogMapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 异步建单事务：认领请求 → 条件扣库存 → 占额度 → 建单 → 写流水 → 请求置成功。
 */
@Service
public class AsyncOrderCreateTxService {

    private static final String OP_PRE_DECR = "PRE_DECR";

    @Resource
    private SeckillRequestMapper seckillRequestMapper;
    @Resource
    private SeckillStockMapper seckillStockMapper;
    @Resource
    private SeckillUserQuotaMapper seckillUserQuotaMapper;
    @Resource
    private StockOpLogMapper stockOpLogMapper;
    @Resource
    private SeckillActivityMapper seckillActivityMapper;
    @Resource
    private OrderService orderService;
    @Resource
    private ExperimentConfigHolder experimentConfigHolder;
    @Resource
    private FaultInjector faultInjector;
    @Resource
    private Clock clock;

    /**
     * 返回 false 表示请求已被处理（重复消息），消费者直接 ACK，不重复建单。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean createOrder(String requestId) {
        if (faultInjector.enabled("db.slow")) {
            sleepForSlowDb();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (seckillRequestMapper.claim(requestId, now) == 0) {
            return false;
        }
        SeckillRequest request = seckillRequestMapper.selectById(requestId);
        if (request == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "秒杀请求不存在");
        }
        long activityId = request.getActivityId();
        long userId = request.getUserId();
        int quantity = request.getQuantity();

        SeckillActivity activity = seckillActivityMapper.selectById(activityId);
        if (activity == null) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_FOUND);
        }
        // precheck 关闭时没有 Lua 校验，这里兜底活动状态与时间窗口
        if (activity.getStatus().equals(2)
                || now.isBefore(activity.getStartAt()) || now.isAfter(activity.getEndAt())) {
            throw new BizException(ErrorCode.ACTIVITY_UNAVAILABLE);
        }

        // 1. 条件扣减库存：与同步路径保持先库存、后额度的加锁顺序
        int stockRows = seckillStockMapper.reduceStock(activityId, quantity);
        if (stockRows == 0) {
            throw new BizException(ErrorCode.SELL_OUT);
        }
        SeckillStock stock = seckillStockMapper.selectOne(new LambdaQueryWrapper<SeckillStock>()
                .eq(SeckillStock::getActivityId, activityId));
        int afterAvailable = stock.getAvailable();
        int beforeAvailable = afterAvailable + quantity;

        // 2. 条件占用额度
        int quotaRows = seckillUserQuotaMapper.reduceQuota(userId, activityId, quantity,
                activity.getLimitPerUser());
        if (quotaRows == 0) {
            occupyFirstQuota(userId, activityId, quantity, activity.getLimitPerUser());
        }

        // 3. 建单（uk_request_id 兜底重复消费）
        BigDecimal amount = activity.getPrice()
                .multiply(BigDecimal.valueOf(quantity))
                .setScale(2, RoundingMode.HALF_UP);
        LocalDateTime payDeadline = now.plus(experimentConfigHolder.current().getCloseDelay());
        String orderNo = orderService.createOrder(requestId, userId, activityId, quantity, amount, payDeadline);

        // 4. PRE_DECR 流水
        StockOpLog opLog = new StockOpLog();
        opLog.setActivityId(activityId);
        opLog.setUserId(userId);
        opLog.setBizNo(requestId);
        opLog.setOpType(OP_PRE_DECR);
        opLog.setQty(quantity);
        opLog.setBeforeAvailable(beforeAvailable);
        opLog.setAfterAvailable(afterAvailable);
        opLog.setCreatedAt(now);
        stockOpLogMapper.insert(opLog);

        // 5. 请求置成功（1 → 2）
        seckillRequestMapper.markSuccess(requestId, orderNo, now);
        return true;
    }

    private void sleepForSlowDb() {
        try {
            Thread.sleep(200L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 首次购买时插入额度行；并发插入撞唯一键则回退为条件更新。
     */
    private void occupyFirstQuota(long userId, long activityId, int quantity, Integer limitPerUser) {
        if (limitPerUser == null || quantity > limitPerUser) {
            throw new BizException(ErrorCode.LIMIT_EXCEEDED);
        }
        SeckillUserQuota quota = new SeckillUserQuota();
        quota.setActivityId(activityId);
        quota.setUserId(userId);
        quota.setBought(quantity);
        try {
            seckillUserQuotaMapper.insert(quota);
        } catch (DuplicateKeyException e) {
            int rows = seckillUserQuotaMapper.reduceQuota(userId, activityId, quantity, limitPerUser);
            if (rows == 0) {
                throw new BizException(ErrorCode.LIMIT_EXCEEDED);
            }
        }
    }
}
