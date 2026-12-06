package com.seckilllab.order.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.seckilllab.order.entity.SeckillOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 秒杀订单 Mapper。
 */
@Mapper
public interface SeckillOrderMapper extends BaseMapper<SeckillOrder> {

    /**
     * 预支付前锁订单行，串行化“检查支付单 + 建支付单”，避免并发重复支付单。
     */
    @Select("select * from seckill_order where order_no = #{orderNo} for update")
    SeckillOrder selectByOrderNoForUpdate(@Param("orderNo") String orderNo);

    /**
     * 关单：仅当订单仍待支付且已到期时才更新，影响行数 0 表示无需关闭（已支付/已关闭/未到期）。
     */
    @Update("update seckill_order set status = 4, close_time = #{now} "
            + "where order_no = #{orderNo} and status = 0 and pay_deadline <= #{now}")
    int closeTimeout(@Param("orderNo") String orderNo, @Param("now") LocalDateTime now);

    /**
     * 支付成功：待支付（0）→ 已支付（1）。
     */
    @Update("update seckill_order set status = 1, paid_time = #{paidTime} "
            + "where order_no = #{orderNo} and status = 0")
    int markPaid(@Param("orderNo") String orderNo, @Param("paidTime") LocalDateTime paidTime);

    /**
     * 发起退款：已支付（1）→ 退款中（5）。
     */
    @Update("update seckill_order set status = 5 where order_no = #{orderNo} and status = 1")
    int markRefunding(@Param("orderNo") String orderNo);

    /**
     * 退款完成：退款中（5）→ 已退款（6）。
     */
    @Update("update seckill_order set status = 6 where order_no = #{orderNo} and status = 5")
    int markRefunded(@Param("orderNo") String orderNo);

    @Select("select coalesce(sum(quantity), 0) from seckill_order where activity_id = #{activityId}")
    long sumQuantityByActivity(@Param("activityId") long activityId);

    @Select("select coalesce(sum(quantity), 0) from seckill_order "
            + "where activity_id = #{activityId} and status in (1, 2, 3, 5, 6)")
    long sumPaidQuantityByActivity(@Param("activityId") long activityId);

    @Select("select coalesce(sum(quantity), 0) from seckill_order "
            + "where activity_id = #{activityId} and status = 4")
    long sumClosedQuantityByActivity(@Param("activityId") long activityId);
}
