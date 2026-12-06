package com.seckilllab.seckill.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.seckilllab.seckill.entity.SeckillStock;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;
import org.springframework.cache.annotation.CacheEvict;

/**
 * 活动库存 Mapper。
 */
@Mapper
public interface SeckillStockMapper extends BaseMapper<SeckillStock> {
    @Update("update seckill_stock set available = available - #{quantity} ,sold = sold + #{quantity} " +
            "where activity_id = #{activityId} and available >= #{quantity}")
    int reduceStock(long activityId, int quantity);

    /**
     * 关单回补：可用库存加回、sold 同步扣回，保持 total = available + sold 恒成立。
     */
    @Update("update seckill_stock set available = available + #{quantity} ,sold = sold - #{quantity} " +
            "where activity_id = #{activityId}")
    int restoreStock(long activityId, int quantity);
}
