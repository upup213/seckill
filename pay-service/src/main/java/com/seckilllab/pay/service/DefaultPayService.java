package com.seckilllab.pay.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.fault.FaultInjector;
import com.seckilllab.common.id.SnowflakeIdGenerator;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.order.api.OrderService;
import com.seckilllab.order.api.dto.OrderView;
import com.seckilllab.pay.api.PayService;
import com.seckilllab.pay.api.dto.CallbackRequest;
import com.seckilllab.pay.api.dto.CallbackResult;
import com.seckilllab.pay.api.dto.PayView;
import com.seckilllab.pay.api.dto.PrepayResult;
import com.seckilllab.pay.api.dto.RefundResult;
import com.seckilllab.pay.channel.GatewayStatus;
import com.seckilllab.pay.channel.PayChannel;
import com.seckilllab.pay.entity.PaymentOrder;
import com.seckilllab.pay.mapper.PaymentOrderMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 支付服务：预支付、回调、主动查单补偿、退款。
 */
@Slf4j
@Service
public class DefaultPayService implements PayService {

    private static final String TRADE_SUCCESS = "SUCCESS";
    private static final long CALLBACK_DELAY_MILLIS = 200L;

    private final PaymentOrderMapper paymentOrderMapper;
    private final OrderService orderService;
    private final PayChannel payChannel;
    private final PaySuccessService paySuccessService;
    private final PayCallbackTxService payCallbackTxService;
    private final PayCallbackLogWriter payCallbackLogWriter;
    private final PayRefundTxService payRefundTxService;
    private final SnowflakeIdGenerator idGenerator;
    private final Clock clock;
    private final FaultInjector faultInjector;

    public DefaultPayService(PaymentOrderMapper paymentOrderMapper,
                             OrderService orderService,
                             PayChannel payChannel,
                             PaySuccessService paySuccessService,
                             PayCallbackTxService payCallbackTxService,
                             PayCallbackLogWriter payCallbackLogWriter,
                             PayRefundTxService payRefundTxService,
                             SnowflakeIdGenerator idGenerator,
                             Clock clock,
                             FaultInjector faultInjector) {
        this.paymentOrderMapper = paymentOrderMapper;
        this.orderService = orderService;
        this.payChannel = payChannel;
        this.paySuccessService = paySuccessService;
        this.payCallbackTxService = payCallbackTxService;
        this.payCallbackLogWriter = payCallbackLogWriter;
        this.payRefundTxService = payRefundTxService;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.faultInjector = faultInjector;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PrepayResult prepay(long userId, String orderNo) {
        // 锁订单行，串行化“查支付单 + 建支付单”，防止并发重复预支付
        OrderView order = orderService.lockOrderByNo(orderNo);
        if (order == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        if (order.getUserId() == null || order.getUserId() != userId) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权支付他人订单");
        }
        if (order.getStatus() == null || order.getStatus() != 0) {
            throw new BizException(ErrorCode.PAY_FAILED, "订单不是待支付状态");
        }
        if (order.getPayDeadline() == null || LocalDateTime.now(clock).isAfter(order.getPayDeadline())) {
            throw new BizException(ErrorCode.PAY_FAILED, "订单已超过支付截止时间");
        }
        PaymentOrder existing = paymentOrderMapper.selectOne(new LambdaQueryWrapper<PaymentOrder>()
                .eq(PaymentOrder::getOrderNo, orderNo)
                .in(PaymentOrder::getStatus, 0, 1, 2));
        if (existing != null) {
            throw new BizException(ErrorCode.DUPLICATE_REQUEST,
                    "订单已有支付单: " + existing.getPayNo());
        }

        String payNo = idGenerator.nextPayNo();
        Map<String, String> mockParams = payChannel.createPayment(payNo, orderNo, order.getAmount());

        LocalDateTime now = LocalDateTime.now(clock);
        PaymentOrder paymentOrder = new PaymentOrder();
        paymentOrder.setPayNo(payNo);
        paymentOrder.setOrderNo(orderNo);
        paymentOrder.setAmount(order.getAmount());
        paymentOrder.setStatus(1);
        paymentOrder.setCreatedAt(now);
        paymentOrder.setUpdatedAt(now);
        paymentOrderMapper.insert(paymentOrder);

        PrepayResult result = new PrepayResult();
        result.setPayNo(payNo);
        result.setOrderNo(orderNo);
        result.setAmount(order.getAmount());
        result.setStatus(1);
        result.setMockParams(mockParams);
        return result;
    }

    @Override
    public CallbackResult handleCallback(String rawBody, CallbackRequest request, Map<String, String> headers) {
        if (faultInjector.enabled("pay.callback.delay")) {
            sleepForDelay();
        }
        CallbackResult result = processCallback(rawBody, request);
        if (faultInjector.enabled("pay.callback.repeat")) {
            try {
                processCallback(rawBody, request);
            } catch (RuntimeException e) {
                log.debug("模拟重复回调第二次处理返回异常 request={}", request.getCallbackNo(), e);
            }
        }
        return result;
    }

    private CallbackResult processCallback(String rawBody, CallbackRequest request) {
        if (request.getPayNo() == null || request.getPayNo().isBlank()
                || request.getCallbackNo() == null || request.getCallbackNo().isBlank()
                || request.getAmount() == null || request.getTradeStatus() == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "回调参数不完整");
        }
        boolean tampered = faultInjector.enabled("pay.callback.tamper");
        if (tampered || !payChannel.verify(request)) {
            payCallbackLogWriter.write(request.getCallbackNo(), request.getPayNo(), rawBody, 2);
            throw new BizException(ErrorCode.SIGN_INVALID, "回调验签失败");
        }
        PaymentOrder paymentOrder = paymentOrderMapper.selectOne(new LambdaQueryWrapper<PaymentOrder>()
                .eq(PaymentOrder::getPayNo, request.getPayNo()));
        if (paymentOrder == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在");
        }
        if (paymentOrder.getAmount().compareTo(request.getAmount()) != 0) {
            payCallbackLogWriter.write(request.getCallbackNo(), request.getPayNo(), rawBody, 3);
            throw new BizException(ErrorCode.AMOUNT_MISMATCH, "回调金额与支付单不一致");
        }
        if (!TRADE_SUCCESS.equals(request.getTradeStatus())) {
            throw new BizException(ErrorCode.PAY_FAILED, "支付状态非成功");
        }
        if (paymentOrder.getStatus() != null && paymentOrder.getStatus() == 2) {
            payCallbackLogWriter.write(request.getCallbackNo(), request.getPayNo(), rawBody, 1);
            return duplicateResult();
        }

        // 网关侧记录成功，供主动查单补偿使用
        payChannel.markPaid(request.getPayNo());
        boolean processed;
        try {
            processed = payCallbackTxService.process(request.getPayNo(), request.getCallbackNo(), rawBody);
        } catch (DuplicateKeyException e) {
            processed = false;
        }
        if (!processed) {
            payCallbackLogWriter.write(request.getCallbackNo(), request.getPayNo(), rawBody, 1);
            return duplicateResult();
        }
        CallbackResult result = new CallbackResult();
        result.setResult(0);
        result.setMessage("success");
        result.setDuplicate(false);
        return result;
    }

    @Override
    public PayView query(long userId, String payNo) {
        PaymentOrder paymentOrder = findPaymentOrder(payNo);
        OrderView order = orderService.findOrderByNo(paymentOrder.getOrderNo());
        if (order == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        if (order.getUserId() == null || order.getUserId() != userId) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查询他人支付单");
        }

        if (paymentOrder.getStatus() == null || paymentOrder.getStatus() != 2) {
            compensateFromGateway(payNo);
            paymentOrder = findPaymentOrder(payNo);
        }
        return payView(paymentOrder);
    }

    /**
     * 主动查单补偿：网关已成功但 DB 未更新时，复用支付成功处理函数。
     */
    private void compensateFromGateway(String payNo) {
        try {
            if (payChannel.query(payNo) == GatewayStatus.SUCCESS) {
                if (paySuccessService.markPaid(payNo)) {
                    payCallbackLogWriter.write("QUERY-" + payNo, payNo, "query-compensation", 0);
                    log.info("主动查单补偿成功 payNo={}", payNo);
                }
            }
        } catch (Exception e) {
            log.warn("主动查单失败 payNo={}", payNo, e);
        }
    }

    @Override
    public RefundResult refund(long userId, String payNo) {
        return payRefundTxService.refund(userId, payNo);
    }

    private PaymentOrder findPaymentOrder(String payNo) {
        PaymentOrder paymentOrder = paymentOrderMapper.selectOne(new LambdaQueryWrapper<PaymentOrder>()
                .eq(PaymentOrder::getPayNo, payNo));
        if (paymentOrder == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在");
        }
        return paymentOrder;
    }

    private PayView payView(PaymentOrder paymentOrder) {
        PayView view = new PayView();
        view.setPayNo(paymentOrder.getPayNo());
        view.setOrderNo(paymentOrder.getOrderNo());
        view.setAmount(paymentOrder.getAmount());
        view.setStatus(paymentOrder.getStatus());
        view.setCreatedAt(paymentOrder.getCreatedAt());
        view.setUpdatedAt(paymentOrder.getUpdatedAt());
        return view;
    }

    private CallbackResult duplicateResult() {
        CallbackResult result = new CallbackResult();
        result.setResult(1);
        result.setMessage("duplicate callback");
        result.setDuplicate(true);
        return result;
    }

    private void sleepForDelay() {
        try {
            Thread.sleep(CALLBACK_DELAY_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
