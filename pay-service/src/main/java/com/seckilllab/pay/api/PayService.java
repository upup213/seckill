package com.seckilllab.pay.api;

import com.seckilllab.pay.api.dto.CallbackRequest;
import com.seckilllab.pay.api.dto.CallbackResult;
import com.seckilllab.pay.api.dto.PayView;
import com.seckilllab.pay.api.dto.PrepayResult;
import com.seckilllab.pay.api.dto.RefundResult;

import java.util.Map;

/**
 * 支付服务。
 */
public interface PayService {

    PrepayResult prepay(long userId, String orderNo);

    CallbackResult handleCallback(String rawBody, CallbackRequest request, Map<String, String> headers);

    PayView query(long userId, String payNo);

    RefundResult refund(long userId, String payNo);
}
