package com.seckilllab.pay.api;

/**
 * Mock 支付渠道测试入口：模拟用户支付与渠道回调投递。
 */
public interface MockGatewayService {

    /**
     * 渠道侧标记支付成功（相当于用户在收银台完成付款），不发送回调。
     */
    void pay(String payNo);

    /**
     * 投递回调；times 表示重复次数，intervalMillis 表示相邻两次间隔。
     * 返回实际接受投递的次数。
     */
    int notify(String payNo, int times, long intervalMillis, boolean tamperSign, boolean tamperAmount);
}
