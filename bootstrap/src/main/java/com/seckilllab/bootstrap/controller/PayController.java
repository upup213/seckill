package com.seckilllab.bootstrap.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seckilllab.bootstrap.controller.dto.PrepayRequest;
import com.seckilllab.bootstrap.controller.dto.RefundRequest;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.common.result.Result;
import com.seckilllab.common.web.UserContext;
import com.seckilllab.pay.api.PayService;
import com.seckilllab.pay.api.dto.CallbackRequest;
import com.seckilllab.pay.api.dto.CallbackResult;
import com.seckilllab.pay.api.dto.PayView;
import com.seckilllab.pay.api.dto.PrepayResult;
import com.seckilllab.pay.api.dto.RefundResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 支付入口。
 */
@RestController
@RequestMapping("/api/pay")
public class PayController {

    private final PayService payService;
    private final ObjectMapper objectMapper;

    public PayController(PayService payService, ObjectMapper objectMapper) {
        this.payService = payService;
        this.objectMapper = objectMapper;
    }

    @PostMapping("/prepay")
    public Result<PrepayResult> prepay(@Valid @RequestBody PrepayRequest body) {
        return Result.ok(payService.prepay(UserContext.requireUserId(), body.getOrderNo()));
    }

    /**
     * 支付网关回调，不走用户鉴权；保留原始报文用于验签与审计。
     */
    @PostMapping("/callback")
    public Result<CallbackResult> callback(@RequestBody String rawBody,
                                           @RequestHeader Map<String, String> headers) {
        CallbackRequest request;
        try {
            request = objectMapper.readValue(rawBody, CallbackRequest.class);
        } catch (JsonProcessingException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "回调报文格式非法");
        }
        return Result.ok(payService.handleCallback(rawBody, request, headers));
    }

    @GetMapping("/{payNo}/query")
    public Result<PayView> query(@PathVariable String payNo) {
        return Result.ok(payService.query(UserContext.requireUserId(), payNo));
    }

    @PostMapping("/refund")
    public Result<RefundResult> refund(@Valid @RequestBody RefundRequest body) {
        return Result.ok(payService.refund(UserContext.requireUserId(), body.getPayNo()));
    }
}
