package com.seckilllab.pay.service;

import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.pay.api.MockGatewayService;
import com.seckilllab.pay.channel.MockGatewayCallbackSimulator;
import com.seckilllab.pay.channel.MockPayChannel;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Mock 渠道控制：先 pay 再 notify，可只 pay 不 notify 模拟回调丢失。
 */
@Service
public class DefaultMockGatewayService implements MockGatewayService {

    @Resource
    private MockPayChannel mockPayChannel;
    @Resource
    private MockGatewayCallbackSimulator callbackSimulator;

    @Override
    public void pay(String payNo) {
        if (!mockPayChannel.exists(payNo)) {
            throw new BizException(ErrorCode.NOT_FOUND, "Mock 渠道不存在该支付单");
        }
        mockPayChannel.markPaid(payNo);
    }

    @Override
    public int notify(String payNo, int times, long intervalMillis,
                      boolean tamperSign, boolean tamperAmount) {
        if (!mockPayChannel.exists(payNo)) {
            throw new BizException(ErrorCode.NOT_FOUND, "Mock 渠道不存在该支付单");
        }
        if (!mockPayChannel.isPaid(payNo)) {
            throw new BizException(ErrorCode.CONFLICT, "渠道侧尚未支付，请先调用 pay");
        }
        Map<String, String> params = mockPayChannel.callbackParams(payNo);
        return callbackSimulator.notify(params, times, intervalMillis, tamperSign, tamperAmount);
    }
}
