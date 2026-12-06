package com.seckilllab.bootstrap.controller;

import com.seckilllab.bootstrap.controller.dto.MockNotifyRequest;
import com.seckilllab.common.result.Result;
import com.seckilllab.pay.api.MockGatewayService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Mock 支付渠道测试入口：先模拟用户付款，再决定是否/投递几次回调。
 */
@RestController
@RequestMapping("/api/admin/mock-gateway")
public class MockGatewayController {

    private final MockGatewayService mockGatewayService;

    public MockGatewayController(MockGatewayService mockGatewayService) {
        this.mockGatewayService = mockGatewayService;
    }

    @PostMapping("/{payNo}/pay")
    public Result<Void> pay(@PathVariable String payNo) {
        mockGatewayService.pay(payNo);
        return Result.ok(null);
    }

    @PostMapping("/{payNo}/notify")
    public Result<Integer> notify(@PathVariable String payNo,
                                  @RequestBody(required = false) MockNotifyRequest request) {
        MockNotifyRequest params = request == null ? new MockNotifyRequest() : request;
        int times = mockGatewayService.notify(payNo, params.getTimes(), params.getIntervalMillis(),
                params.isTamperSign(), params.isTamperAmount());
        return Result.ok(times);
    }
}
