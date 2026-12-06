package com.seckilllab.pay.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.seckilllab.pay.entity.PaymentOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 支付单 Mapper。
 */
@Mapper
public interface PaymentOrderMapper extends BaseMapper<PaymentOrder> {

    /**
     * 支付成功：已创建/支付中（0/1）→ 成功（2）。
     */
    @Update("update payment_order set status = 2, updated_at = #{now} "
            + "where pay_no = #{payNo} and status in (0, 1)")
    int markSuccess(@Param("payNo") String payNo, @Param("now") LocalDateTime now);

    /**
     * 发起退款：成功（2）→ 退款中（4）。
     */
    @Update("update payment_order set status = 4, updated_at = #{now} "
            + "where pay_no = #{payNo} and status = 2")
    int markRefunding(@Param("payNo") String payNo, @Param("now") LocalDateTime now);

    /**
     * 退款完成：退款中（4）→ 已退款（5）。
     */
    @Update("update payment_order set status = 5, updated_at = #{now} "
            + "where pay_no = #{payNo} and status = 4")
    int markRefunded(@Param("payNo") String payNo, @Param("now") LocalDateTime now);
}
