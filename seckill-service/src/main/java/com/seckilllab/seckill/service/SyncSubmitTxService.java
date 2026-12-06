package com.seckilllab.seckill.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.fault.FaultInjector;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.order.api.OrderService;
import com.seckilllab.seckill.entity.SeckillStock;
import com.seckilllab.seckill.entity.SeckillUserQuota;
import com.seckilllab.seckill.entity.StockOpLog;
import com.seckilllab.seckill.mapper.SeckillStockMapper;
import com.seckilllab.seckill.mapper.SeckillUserQuotaMapper;
import com.seckilllab.seckill.mapper.StockOpLogMapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 同步落单的数据库事务边界。
 * 独立成 Bean，避免同类自调用绕过 Spring AOP 导致 @Transactional 失效。
 */
@Service
public class SyncSubmitTxService {

    private static final String OP_PRE_DECR = "PRE_DECR";

    @Resource
    private SeckillStockMapper seckillStockMapper;
    @Resource
    private SeckillUserQuotaMapper seckillUserQuotaMapper;
    @Resource
    private StockOpLogMapper stockOpLogMapper;
    @Resource
    private OrderService orderService;
    @Resource
    private Clock clock;
    @Resource
    private FaultInjector faultInjector;

    @Transactional(rollbackFor = Exception.class)
    public String handleDBSubmit(long userId, long activityId, int quantity, String requestId,
                                 Integer limitPerUser, BigDecimal amount, LocalDateTime payDeadline) {
        if (faultInjector.enabled("db.slow")) {
            sleepForSlowDb();
        }
        // 1. 条件扣减库存：影响行数为 0 即售罄，直接回滚
        int stockRows = seckillStockMapper.reduceStock(activityId, quantity);
        if (stockRows == 0) {
            throw new BizException(ErrorCode.SELL_OUT);
        }
        // 库存行锁已持有到事务结束，这里读到的 available 就是扣减后的准确值
        SeckillStock stock = seckillStockMapper.selectOne(new LambdaQueryWrapper<SeckillStock>()
                .eq(SeckillStock::getActivityId, activityId));
        int afterAvailable = stock.getAvailable();
        int beforeAvailable = afterAvailable + quantity;

        // 2. 条件占用额度：影响行数为 0 时可能是首次购买（无额度行）或超限购
        int quotaRows = seckillUserQuotaMapper.reduceQuota(userId, activityId, quantity, limitPerUser);
        if (quotaRows == 0) {
            occupyFirstQuota(userId, activityId, quantity, limitPerUser);
        }

        // 3. 建单（order-service 内靠 uk_request_id 兜底重复请求）
        String orderNo = orderService.createOrder(requestId, userId, activityId, quantity, amount, payDeadline);

        // 4. PRE_DECR 流水，与业务写入同事务，回滚时一起消失
        StockOpLog opLog = new StockOpLog();
        opLog.setActivityId(activityId);
        opLog.setUserId(userId);
        opLog.setBizNo(requestId);
        opLog.setOpType(OP_PRE_DECR);
        opLog.setQty(quantity);
        opLog.setBeforeAvailable(beforeAvailable);
        opLog.setAfterAvailable(afterAvailable);
        opLog.setCreatedAt(LocalDateTime.now(clock));
        stockOpLogMapper.insert(opLog);

        // sync 模式不写 seckill_request，重复提交由 seckill_order.uk_request_id 挡住
        return orderNo;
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
            // 另一个请求已经建好额度行，改走条件更新
            int rows = seckillUserQuotaMapper.reduceQuota(userId, activityId, quantity, limitPerUser);
            if (rows == 0) {
                throw new BizException(ErrorCode.LIMIT_EXCEEDED);
            }
        }
    }
}
