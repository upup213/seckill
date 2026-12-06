package com.seckilllab.seckill.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.seckilllab.seckill.entity.StockOpLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 库存操作流水 Mapper。
 */
@Mapper
public interface StockOpLogMapper extends BaseMapper<StockOpLog> {

    /**
     * 按活动 + 操作类型汇总数量，用于四方对账。
     */
    @Select("select coalesce(sum(qty), 0) from stock_op_log "
            + "where activity_id = #{activityId} and op_type = #{opType}")
    long sumQty(@Param("activityId") long activityId, @Param("opType") String opType);
}
