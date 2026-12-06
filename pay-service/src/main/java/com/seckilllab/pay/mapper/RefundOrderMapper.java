package com.seckilllab.pay.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.seckilllab.pay.entity.RefundOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 退款单 Mapper。
 */
@Mapper
public interface RefundOrderMapper extends BaseMapper<RefundOrder> {

    @Update("update refund_order set status = 1, updated_at = #{now} "
            + "where refund_no = #{refundNo} and status = 0")
    int markSuccess(@Param("refundNo") String refundNo, @Param("now") LocalDateTime now);

    @Update("update refund_order set status = 2, updated_at = #{now} "
            + "where refund_no = #{refundNo} and status = 0")
    int markFailed(@Param("refundNo") String refundNo, @Param("now") LocalDateTime now);
}
