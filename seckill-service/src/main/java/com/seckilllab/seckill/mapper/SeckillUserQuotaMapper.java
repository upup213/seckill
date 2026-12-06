package com.seckilllab.seckill.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.seckilllab.seckill.entity.SeckillUserQuota;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;

/**
 * 用户限购额度 Mapper。
 */
@Mapper
public interface SeckillUserQuotaMapper extends BaseMapper<SeckillUserQuota> {
    @Update("update seckill_user_quota set bought = bought + #{quantity} " +
            "where user_id = #{userId} and activity_id = #{activityId} and bought + #{quantity} <= #{limitPerUser}")
    int reduceQuota(long userId, long activityId, int quantity, Integer limitPerUser);

    /**
     * 关单回补额度：已购数量减回。
     */
    @Update("update seckill_user_quota set bought = bought - #{quantity} " +
            "where user_id = #{userId} and activity_id = #{activityId} and bought >= #{quantity}")
    int restoreQuota(long userId, long activityId, int quantity);
}
