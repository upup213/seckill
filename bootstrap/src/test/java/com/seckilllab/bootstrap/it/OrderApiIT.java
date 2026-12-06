package com.seckilllab.bootstrap.it;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 订单查询与订单状态机（超时关单）用例。
 */
class OrderApiIT extends AbstractApiIT {

    @Test
    @DisplayName("TC-ORDER-001 本人查询订单成功")
    void orderQuery_ownerSuccess() {
        String orderNo = createSyncOrder(USER_A, 1);

        ResponseEntity<String> response = getOrder(USER_A, orderNo);

        assertOk(response);
        assertThat(data(response).path("orderNo").asText()).isEqualTo(orderNo);
        assertThat(data(response).path("status").asInt()).isEqualTo(0);
        assertThat(data(response).path("userId").asLong()).isEqualTo(USER_A);
    }

    @Test
    @DisplayName("TC-ORDER-002 查询他人订单：返回 403")
    void orderQuery_otherUser() {
        String orderNo = createSyncOrder(USER_A, 1);

        ResponseEntity<String> response = getOrder(USER_C, orderNo);

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(bizCode(response)).isEqualTo(40300);
    }

    @Test
    @DisplayName("TC-ORDER-003 查询不存在订单：返回 404")
    void orderQuery_notFound() {
        ResponseEntity<String> response = getOrder(USER_A, "NO-SUCH-ORDER");

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(bizCode(response)).isEqualTo(40400);
    }

    @Test
    @DisplayName("TC-ORDER-004 查询订单缺少用户身份：返回 401")
    void orderQuery_missingUser() {
        ResponseEntity<String> response = get("/api/orders/NO-SUCH-ORDER", Map.of());

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(bizCode(response)).isEqualTo(40100);
    }

    @Test
    @DisplayName("TC-ORDER-005 超时未支付：订单关闭，库存与额度回补，写 ROLLBACK 流水")
    void timeoutClose_closesOrderAndRestoresStock() {
        setExperiment("sync", true, "2s");
        String requestId = "close-1";
        ResponseEntity<String> submitted = submit(USER_A, requestId, 1);
        assertOk(submitted);
        String orderNo = data(submitted).path("orderNo").asText();

        awaitOrderStatus(USER_A, orderNo, 4, Duration.ofSeconds(30));

        assertThat(count("select available from seckill_stock where activity_id=1")).isEqualTo(1000);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(0);
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='ROLLBACK'", orderNo))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select bought from seckill_user_quota where activity_id=1 and user_id=?", Integer.class, USER_A))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                "select close_time is not null from seckill_order where order_no=?", Boolean.class, orderNo))
                .isTrue();
    }

    @Test
    @DisplayName("TC-ORDER-006 已支付订单不会被超时关单")
    void paidOrder_notClosed() throws InterruptedException {
        setExperiment("sync", true, "3s");
        String requestId = "paid-noclose-1";
        ResponseEntity<String> submitted = submit(USER_A, requestId, 1);
        assertOk(submitted);
        String orderNo = data(submitted).path("orderNo").asText();

        ResponseEntity<String> prepaid = prepay(USER_A, orderNo);
        assertOk(prepaid);
        String payNo = data(prepaid).path("payNo").asText();
        assertOk(gatewayPay(payNo));
        assertOk(gatewayNotify(payNo, 1));
        awaitOrderStatus(USER_A, orderNo, 1, Duration.ofSeconds(15));

        Thread.sleep(8_000);

        assertThat(data(getOrder(USER_A, orderNo)).path("status").asInt()).isEqualTo(1);
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='ROLLBACK'", orderNo))
                .isZero();
    }

    @Test
    @DisplayName("TC-ORDER-007 已关闭订单不能预支付")
    void prepay_afterClose_rejected() {
        setExperiment("sync", true, "2s");
        ResponseEntity<String> submitted = submit(USER_A, "close-prepay-1", 1);
        assertOk(submitted);
        String orderNo = data(submitted).path("orderNo").asText();
        awaitOrderStatus(USER_A, orderNo, 4, Duration.ofSeconds(30));

        ResponseEntity<String> response = prepay(USER_A, orderNo);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(30001);
    }

    @Test
    @DisplayName("TC-ORDER-008 已关闭订单的支付单不能退款")
    void refund_paymentOfClosedOrder_rejected() {
        setExperiment("sync", true, "2s");
        ResponseEntity<String> submitted = submit(USER_A, "close-refund-1", 1);
        assertOk(submitted);
        String orderNo = data(submitted).path("orderNo").asText();

        ResponseEntity<String> prepaid = prepay(USER_A, orderNo);
        assertOk(prepaid);
        String payNo = data(prepaid).path("payNo").asText();

        awaitOrderStatus(USER_A, orderNo, 4, Duration.ofSeconds(30));

        ResponseEntity<String> response = refund(USER_A, payNo);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(30001);
        assertThat(count("select count(*) from refund_order where pay_no=?", payNo)).isZero();
    }
}
