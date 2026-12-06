package com.seckilllab.seckill.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.order.api.OrderService;
import com.seckilllab.order.api.dto.OrderView;
import com.seckilllab.seckill.entity.SeckillStock;
import com.seckilllab.seckill.entity.StockOpLog;
import com.seckilllab.seckill.mapper.SeckillStockMapper;
import com.seckilllab.seckill.mapper.SeckillUserQuotaMapper;
import com.seckilllab.seckill.mapper.StockOpLogMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 超时关单编排：订单状态由 order-service 条件更新，库存与额度回补归 seckill-service。
 */
@Service
public class TimeoutOrderCloseService {

    private static final String OP_ROLLBACK = "ROLLBACK";

    @Resource
    private OrderService orderService;
    @Resource
    private SeckillStockMapper seckillStockMapper;
    @Resource
    private SeckillUserQuotaMapper seckillUserQuotaMapper;
    @Resource
    private StockOpLogMapper stockOpLogMapper;
    @Resource
    private SeckillRedisService seckillRedisService;
    @Resource
    private Clock clock;

    @Transactional(rollbackFor = Exception.class)
    public boolean closeTimeoutOrder(String orderNo) {
        OrderView order = orderService.findOrderByNo(orderNo);
        if (order == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        // 订单侧条件更新：已支付/已关闭/未到期都会返回 false，直接结束
        if (!orderService.closeTimeoutOrder(orderNo)) {
            return false;
        }

        long activityId = order.getActivityId();
        long userId = order.getUserId();
        int quantity = order.getQuantity();

        // 先库存行、后额度行，与下单路径保持同一加锁顺序
        seckillStockMapper.restoreStock(activityId, quantity);
        SeckillStock stock = seckillStockMapper.selectOne(new LambdaQueryWrapper<SeckillStock>()
                .eq(SeckillStock::getActivityId, activityId));
        int afterAvailable = stock.getAvailable();
        int beforeAvailable = afterAvailable - quantity;

        seckillUserQuotaMapper.restoreQuota(userId, activityId, quantity);

        // ROLLBACK 流水，与回补同事务，回滚时一起消失
        StockOpLog opLog = new StockOpLog();
        opLog.setActivityId(activityId);
        opLog.setUserId(userId);
        opLog.setBizNo(orderNo);
        opLog.setOpType(OP_ROLLBACK);
        opLog.setQty(quantity);
        opLog.setBeforeAvailable(beforeAvailable);
        opLog.setAfterAvailable(afterAvailable);
        opLog.setCreatedAt(LocalDateTime.now(clock));
        stockOpLogMapper.insert(opLog);

        // Redis 回补只在事务提交后执行，失败交给对账修复
        registerRedisCompensation(activityId, userId, quantity);
        return true;
    }

    private void registerRedisCompensation(long activityId, long userId, int quantity) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                seckillRedisService.restoreOnClose(activityId, userId, quantity);
            }
        });
    }
}
