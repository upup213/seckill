package com.seckilllab.seckill.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.seckilllab.seckill.entity.SeckillRequest;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 秒杀请求 Mapper。
 */
@Mapper
public interface SeckillRequestMapper extends BaseMapper<SeckillRequest> {

    /**
     * 是否存在排队中（0）或建单中（1）的请求，只判断存在性，命中 idx_activity_status。
     * 返回 1 表示存在，返回 null 表示不存在。
     */
    @Select("select 1 from seckill_request "
            + "where activity_id = #{activityId} and status in (0, 1) limit 1")
    Integer existsPendingByActivity(@Param("activityId") long activityId);

    /**
     * 事务内认领：排队中（0）→ 建单中（1），影响行数 0 表示已被处理。
     */
    @Update("update seckill_request set status = 1, updated_at = #{now} "
            + "where request_id = #{requestId} and status = 0")
    int claim(@Param("requestId") String requestId, @Param("now") LocalDateTime now);

    /**
     * 建单成功：建单中（1）→ 成功（2），只前进不回退。
     */
    @Update("update seckill_request set status = 2, order_no = #{orderNo}, updated_at = #{now} "
            + "where request_id = #{requestId} and status = 1")
    int markSuccess(@Param("requestId") String requestId, @Param("orderNo") String orderNo,
                    @Param("now") LocalDateTime now);

    /**
     * 置失败：排队中（0）/ 建单中（1）→ 失败（3）。
     */
    @Update("update seckill_request set status = 3, fail_code = #{failCode}, fail_msg = #{failMsg}, "
            + "updated_at = #{now} where request_id = #{requestId} and status in (0, 1)")
    int markFailed(@Param("requestId") String requestId, @Param("failCode") String failCode,
                   @Param("failMsg") String failMsg, @Param("now") LocalDateTime now);

    /**
     * 补偿任务：扫描长时间停留在排队中/建单中的请求。
     */
    @Select("select * from seckill_request where status in (0, 1) and updated_at < #{before} "
            + "order by updated_at limit #{limit}")
    List<SeckillRequest> selectStale(@Param("before") LocalDateTime before, @Param("limit") int limit);

    /**
     * 对账用：排队中/建单中请求的购买数量之和（已被 Redis 预扣但尚未落 DB）。
     */
    @Select("select coalesce(sum(quantity), 0) from seckill_request "
            + "where activity_id = #{activityId} and status in (0, 1)")
    long sumPendingQuantity(@Param("activityId") long activityId);
}
