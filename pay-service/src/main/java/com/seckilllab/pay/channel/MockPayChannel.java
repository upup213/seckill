package com.seckilllab.pay.channel;

import com.seckilllab.common.fault.FaultInjector;
import com.seckilllab.pay.api.dto.CallbackRequest;
import com.seckilllab.pay.config.PayProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地 Mock 支付渠道：维护渠道侧支付状态与回调报文素材。
 */
@Component
public class MockPayChannel implements PayChannel {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String SUCCESS = "SUCCESS";

    private final PayProperties payProperties;
    private final FaultInjector faultInjector;
    private final Map<String, MockPaymentInfo> payments = new ConcurrentHashMap<>();

    public MockPayChannel(PayProperties payProperties, FaultInjector faultInjector) {
        this.payProperties = payProperties;
        this.faultInjector = faultInjector;
    }

    @Override
    public Map<String, String> createPayment(String payNo, String orderNo, BigDecimal amount) {
        MockPaymentInfo info = new MockPaymentInfo(orderNo, normalizeAmount(amount), "CB" + payNo);
        payments.put(payNo, info);
        return callbackParams(payNo);
    }

    /**
     * 渠道侧回调报文素材：真实渠道下这些字段由渠道返回或在通知中携带。
     */
    public Map<String, String> callbackParams(String payNo) {
        MockPaymentInfo info = payments.get(payNo);
        if (info == null) {
            return null;
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("gateway", payProperties.getMock().getGateway());
        params.put("payNo", payNo);
        params.put("orderNo", info.orderNo);
        params.put("amount", info.amountText);
        params.put("callbackNo", info.callbackNo);
        params.put("tradeStatus", SUCCESS);
        params.put("sign", sign(payNo, info.callbackNo, info.amountText, SUCCESS));
        return params;
    }

    public boolean exists(String payNo) {
        return payments.containsKey(payNo);
    }

    public boolean isPaid(String payNo) {
        MockPaymentInfo info = payments.get(payNo);
        return info != null && info.paid;
    }

    @Override
    public GatewayStatus query(String payNo) {
        if (faultInjector.enabled("gateway.timeout")) {
            throw new IllegalStateException("fault injected: gateway.timeout");
        }
        MockPaymentInfo info = payments.get(payNo);
        if (info == null) {
            return GatewayStatus.UNKNOWN;
        }
        if (info.refunded) {
            return GatewayStatus.REFUNDED;
        }
        return info.paid ? GatewayStatus.SUCCESS : GatewayStatus.PAYING;
    }

    @Override
    public boolean verify(CallbackRequest request) {
        if (request.getPayNo() == null || request.getCallbackNo() == null
                || request.getAmount() == null || request.getTradeStatus() == null
                || request.getSign() == null) {
            return false;
        }
        String expected = sign(request.getPayNo(), request.getCallbackNo(),
                normalizeAmount(request.getAmount()), request.getTradeStatus());
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                request.getSign().getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void markPaid(String payNo) {
        MockPaymentInfo info = payments.get(payNo);
        if (info != null) {
            info.paid = true;
        }
    }

    @Override
    public boolean refund(String refundNo, String payNo, BigDecimal amount) {
        MockPaymentInfo info = payments.get(payNo);
        if (info == null) {
            return false;
        }
        if (info.refunded) {
            return true;
        }
        if (!info.amountText.equals(normalizeAmount(amount))) {
            return false;
        }
        info.refunded = true;
        return true;
    }

    private String normalizeAmount(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private String sign(String payNo, String callbackNo, String amountText, String tradeStatus) {
        String canonical = payNo + "|" + callbackNo + "|" + amountText + "|" + tradeStatus;
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(payProperties.getMock().getSecret()
                    .getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Mock 网关签名失败", e);
        }
    }

    /**
     * 渠道侧支付单记录；重启后丢失，测试需在同一进程内完成支付与回调。
     */
    private static final class MockPaymentInfo {
        private final String orderNo;
        private final String amountText;
        private final String callbackNo;
        private boolean paid;
        private boolean refunded;

        private MockPaymentInfo(String orderNo, String amountText, String callbackNo) {
            this.orderNo = orderNo;
            this.amountText = amountText;
            this.callbackNo = callbackNo;
        }
    }
}
