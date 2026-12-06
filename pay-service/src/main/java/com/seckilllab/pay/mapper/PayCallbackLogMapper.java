package com.seckilllab.pay.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.seckilllab.pay.entity.PayCallbackLog;
import org.apache.ibatis.annotations.Mapper;

/**
 * 支付回调日志 Mapper。
 */
@Mapper
public interface PayCallbackLogMapper extends BaseMapper<PayCallbackLog> {
}
