package com.seckilllab.seckill.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.seckill.api.StockQueryService;
import com.seckilllab.seckill.api.dto.StockSnapshot;
import com.seckilllab.seckill.entity.SeckillRequest;
import com.seckilllab.seckill.entity.SeckillStock;
import com.seckilllab.seckill.entity.StockOpLog;
import com.seckilllab.seckill.mapper.SeckillRequestMapper;
import com.seckilllab.seckill.mapper.SeckillStockMapper;
import com.seckilllab.seckill.mapper.StockOpLogMapper;
import org.springframework.stereotype.Service;

/**
 * 库存查询实现。
 */
@Service
public class DefaultStockQueryService implements StockQueryService {

    private final SeckillStockMapper seckillStockMapper;
    private final StockOpLogMapper stockOpLogMapper;
    private final SeckillRequestMapper seckillRequestMapper;
    private final SeckillRedisService seckillRedisService;

    public DefaultStockQueryService(SeckillStockMapper seckillStockMapper,
                                    StockOpLogMapper stockOpLogMapper,
                                    SeckillRequestMapper seckillRequestMapper,
                                    SeckillRedisService seckillRedisService) {
        this.seckillStockMapper = seckillStockMapper;
        this.stockOpLogMapper = stockOpLogMapper;
        this.seckillRequestMapper = seckillRequestMapper;
        this.seckillRedisService = seckillRedisService;
    }

    @Override
    public StockSnapshot stock(long activityId) {
        StockSnapshot snapshot = new StockSnapshot();
        SeckillStock stock = seckillStockMapper.selectOne(new LambdaQueryWrapper<SeckillStock>()
                .eq(SeckillStock::getActivityId, activityId));
        if (stock != null) {
            snapshot.setTotal(stock.getTotal());
            snapshot.setAvailable(stock.getAvailable());
            snapshot.setSold(stock.getSold());
        }
        snapshot.setRedisAvailable(seckillRedisService.available(activityId));
        return snapshot;
    }

    @Override
    public long countOps(long activityId, String opType) {
        return stockOpLogMapper.selectCount(new LambdaQueryWrapper<StockOpLog>()
                .eq(StockOpLog::getActivityId, activityId)
                .eq(StockOpLog::getOpType, opType));
    }

    @Override
    public long sumOps(long activityId, String opType) {
        return stockOpLogMapper.sumQty(activityId, opType);
    }

    @Override
    public long countPendingRequests(long activityId) {
        return seckillRequestMapper.selectCount(new LambdaQueryWrapper<SeckillRequest>()
                .eq(SeckillRequest::getActivityId, activityId)
                .in(SeckillRequest::getStatus, 0, 1));
    }

    @Override
    public long sumPendingRequestQuantity(long activityId) {
        return seckillRequestMapper.sumPendingQuantity(activityId);
    }
}
