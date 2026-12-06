package com.seckilllab.bootstrap.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Mock 支付渠道接口用例：模拟渠道付款与回调投递。
 */
class MockGatewayApiIT extends AbstractApiIT {

    private String preparePayment() {
        String orderNo = createSyncOrder(USER_A, 1);
        ResponseEntity<String> prepaid = prepay(USER_A, orderNo);
        assertOk(prepaid);
        return data(prepaid).path("payNo").asText();
    }

    @Test
    @DisplayName("TC-GATEWAY-001 渠道付款：支付单不存在的支付单返回 404")
    void pay_unknownPayNo() {
        ResponseEntity<String> response = gatewayPay("NO-SUCH-PAY");

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(bizCode(response)).isEqualTo(40400);
    }

    @Test
    @DisplayName("TC-GATEWAY-002 渠道未付款即通知：返回 409")
    void notify_beforePay() {
        String payNo = preparePayment();

        ResponseEntity<String> response = gatewayNotify(payNo, 1);

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(bizCode(response)).isEqualTo(40900);
    }

    @Test
    @DisplayName("TC-GATEWAY-003 通知次数上限：times=20 被截断为 10")
    void notify_timesClamped() {
        String payNo = preparePayment();
        assertOk(gatewayPay(payNo));

        ResponseEntity<String> response = gatewayNotify(payNo, 20);

        assertOk(response);
        assertThat(data(response).asInt()).isEqualTo(10);
        awaitPaymentStatus(payNo, 2, Duration.ofSeconds(15));
    }

    @Test
    @DisplayName("TC-GATEWAY-004 通知次数为 0：按 1 次投递")
    void notify_zeroTimes() {
        String payNo = preparePayment();
        assertOk(gatewayPay(payNo));

        ResponseEntity<String> response = gatewayNotify(payNo, 0);

        assertOk(response);
        assertThat(data(response).asInt()).isEqualTo(1);
        awaitPaymentStatus(payNo, 2, Duration.ofSeconds(15));
    }

    @Test
    @DisplayName("TC-GATEWAY-005 渠道付款后投递回调：订单已支付")
    void payThenNotify_marksPaid() {
        String payNo = preparePayment();
        assertOk(gatewayPay(payNo));
        assertOk(gatewayNotify(payNo, 1));

        awaitPaymentStatus(payNo, 2, Duration.ofSeconds(15));
        assertThat(count("select status from payment_order where pay_no=?", payNo)).isEqualTo(2);
    }

    @Test
    @DisplayName("TC-GATEWAY-006 管理端接口缺少令牌：返回 401")
    void gateway_requiresAdminToken() {
        ResponseEntity<String> response = post("/api/admin/mock-gateway/any/pay", null, Map.of());

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(bizCode(response)).isEqualTo(40100);
    }
}
