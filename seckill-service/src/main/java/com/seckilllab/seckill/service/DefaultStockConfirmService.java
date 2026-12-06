package com.seckilllab.seckill.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.seckill.api.StockConfirmService;
import com.seckilllab.seckill.entity.SeckillStock;
import com.seckilllab.seckill.entity.StockOpLog;
import com.seckilllab.seckill.mapper.SeckillStockMapper;
import com.seckilllab.seckill.mapper.StockOpLogMapper;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 支付成功确认：写 CONFIRM 流水，uk_biz_op 保证同一订单只确认一次。
 */
@Service
public class DefaultStockConfirmService implements StockConfirmService {

    private static final String OP_CONFIRM = "CONFIRM";

    @Resource
    private SeckillStockMapper seckillStockMapper;
    @Resource
    private StockOpLogMapper stockOpLogMapper;
    @Resource
    private Clock clock;

    @Transactional(rollbackFor = Exception.class)
    @Override
    public void confirm(String orderNo, long activityId, long userId, int quantity) {
        SeckillStock stock = seckillStockMapper.selectOne(new LambdaQueryWrapper<SeckillStock>()
                .eq(SeckillStock::getActivityId, activityId));
        if (stock == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "活动库存不存在");
        }
        StockOpLog opLog = new StockOpLog();
        opLog.setActivityId(activityId);
        opLog.setUserId(userId);
        opLog.setBizNo(orderNo);
        opLog.setOpType(OP_CONFIRM);
        opLog.setQty(quantity);
        opLog.setBeforeAvailable(stock.getAvailable());
        opLog.setAfterAvailable(stock.getAvailable());
        opLog.setCreatedAt(LocalDateTime.now(clock));
        try {
            stockOpLogMapper.insert(opLog);
        } catch (DuplicateKeyException e) {
            // 已确认过：CONFIRM 不改变数量，重复确认直接忽略
        }
    }
}
