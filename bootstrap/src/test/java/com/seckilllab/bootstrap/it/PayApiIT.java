package com.seckilllab.bootstrap.it;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 支付接口用例：预支付、回调、查单、退款。
 */
class PayApiIT extends AbstractApiIT {

    // ------------------------------------------------------------ 预支付

    @Test
    @DisplayName("TC-PAY-001 预支付成功：生成支付单与 Mock 渠道参数")
    void prepay_success() {
        String orderNo = createSyncOrder(USER_A, 1);

        ResponseEntity<String> response = prepay(USER_A, orderNo);

        assertOk(response);
        assertThat(data(response).path("payNo").asText()).isNotBlank();
        assertThat(data(response).path("orderNo").asText()).isEqualTo(orderNo);
        assertThat(data(response).path("status").asInt()).isEqualTo(1);
        assertThat(data(response).path("mockParams").path("sign").asText()).isNotBlank();
        assertThat(count("select count(*) from payment_order where order_no=?", orderNo)).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-PAY-002 订单重复预支付：返回 20004")
    void prepay_duplicate() {
        String orderNo = createSyncOrder(USER_A, 1);
        assertOk(prepay(USER_A, orderNo));

        ResponseEntity<String> response = prepay(USER_A, orderNo);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(20004);
        assertThat(count("select count(*) from payment_order where order_no=?", orderNo)).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-PAY-003 预支付他人订单：返回 403")
    void prepay_otherUser() {
        String orderNo = createSyncOrder(USER_A, 1);

        ResponseEntity<String> response = prepay(USER_C, orderNo);

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(bizCode(response)).isEqualTo(40300);
    }

    @Test
    @DisplayName("TC-PAY-004 预支付不存在订单：返回 404")
    void prepay_orderNotFound() {
        ResponseEntity<String> response = prepay(USER_A, "NO-SUCH-ORDER");

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(bizCode(response)).isEqualTo(40400);
    }

    @Test
    @DisplayName("TC-PAY-005 已支付订单再次预支付：返回 30001")
    void prepay_orderAlreadyPaid() {
        String payNo = createPaidPayment(USER_A);
        String orderNo = jdbcTemplate.queryForObject(
                "select order_no from payment_order where pay_no=?", String.class, payNo);

        ResponseEntity<String> response = prepay(USER_A, orderNo);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(30001);
    }

    @Test
    @DisplayName("TC-PAY-006 超过支付截止时间预支付：返回 30001")
    void prepay_deadlinePassed() {
        String orderNo = createSyncOrder(USER_A, 1);
        jdbcTemplate.update("update seckill_order set pay_deadline = date_sub(now(), interval 1 minute) "
                + "where order_no=?", orderNo);

        ResponseEntity<String> response = prepay(USER_A, orderNo);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(30001);
    }

    // ------------------------------------------------------------ 回调

    @Test
    @DisplayName("TC-PAY-007 支付回调成功：订单已支付、写 CONFIRM 与幂等记录")
    void callback_success() {
        String orderNo = createSyncOrder(USER_A, 1);
        String payNo = data(prepay(USER_A, orderNo)).path("payNo").asText();
        assertOk(gatewayPay(payNo));

        assertOk(gatewayNotify(payNo, 1));
        awaitOrderStatus(USER_A, orderNo, 1, Duration.ofSeconds(15));

        assertThat(count("select status from payment_order where pay_no=?", payNo)).isEqualTo(2);
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='CONFIRM'", orderNo))
                .isEqualTo(1);
        assertThat(count("select count(*) from pay_callback_log where pay_no=? and result=0", payNo))
                .isEqualTo(1);
        assertThat(count("select count(*) from idempotent_record where biz_type='PAY_CALLBACK'"))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("TC-PAY-008 同一回调重复投递：支付单只推进一次")
    void callback_duplicateSameCallbackNo() throws InterruptedException {
        String orderNo = createSyncOrder(USER_A, 1);
        String payNo = data(prepay(USER_A, orderNo)).path("payNo").asText();
        assertOk(gatewayPay(payNo));

        assertOk(gatewayNotify(payNo, 2));
        awaitOrderStatus(USER_A, orderNo, 1, Duration.ofSeconds(15));
        awaitPaymentStatus(payNo, 2, Duration.ofSeconds(15));
        Thread.sleep(800);

        // 同一 callbackNo 只允许一条回调日志，重复投递不会重复确认
        assertThat(count("select count(*) from pay_callback_log where pay_no=?", payNo)).isEqualTo(1);
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='CONFIRM'", orderNo))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("TC-PAY-009 不同回调号重复通知：返回重复结果，不重复确认库存")
    void callback_duplicateDifferentCallbackNo() {
        String payNo = createPaidPayment(USER_A);
        String orderNo = jdbcTemplate.queryForObject(
                "select order_no from payment_order where pay_no=?", String.class, payNo);
        String callbackNo = "CB-NEW-" + System.nanoTime();
        String amount = amountText("99.00", 1);

        ResponseEntity<String> response = callback(payNo, callbackNo, amount, "SUCCESS",
                sign(payNo, callbackNo, amount, "SUCCESS"));

        assertOk(response);
        assertThat(data(response).path("result").asInt()).isEqualTo(1);
        assertThat(data(response).path("duplicate").asBoolean()).isTrue();
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='CONFIRM'", orderNo))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("TC-PAY-010 回调验签失败：返回 30002 并记录失败日志")
    void callback_tamperedSign() {
        String orderNo = createSyncOrder(USER_A, 1);
        String payNo = data(prepay(USER_A, orderNo)).path("payNo").asText();
        assertOk(gatewayPay(payNo));

        assertOk(gatewayNotify(payNo, 1, true, false));

        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(count("select count(*) from pay_callback_log where pay_no=? and result=2", payNo))
                        .isGreaterThanOrEqualTo(1));
        assertThat(count("select status from seckill_order where order_no=?", orderNo)).isZero();
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='CONFIRM'", orderNo))
                .isZero();
    }

    @Test
    @DisplayName("TC-PAY-011 回调金额与支付单不一致：返回 30003 并记录日志")
    void callback_amountMismatch() {
        String orderNo = createSyncOrder(USER_A, 1);
        String payNo = data(prepay(USER_A, orderNo)).path("payNo").asText();
        String callbackNo = "CB-AMOUNT-" + System.nanoTime();
        String tamperedAmount = "99.01";

        ResponseEntity<String> response = callback(payNo, callbackNo, tamperedAmount, "SUCCESS",
                sign(payNo, callbackNo, tamperedAmount, "SUCCESS"));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(30003);
        assertThat(count("select count(*) from pay_callback_log where pay_no=? and result=3", payNo))
                .isEqualTo(1);
        assertThat(count("select status from seckill_order where order_no=?", orderNo)).isZero();
    }

    @Test
    @DisplayName("TC-PAY-012 回调缺少字段：返回 40000")
    void callback_missingFields() {
        ResponseEntity<String> response = post("/api/pay/callback", Map.of("payNo", "P1"), null);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(bizCode(response)).isEqualTo(40000);
    }

    @Test
    @DisplayName("TC-PAY-013 回调支付单不存在：返回 404")
    void callback_paymentNotFound() {
        String callbackNo = "CB-NOT-EXIST-" + System.nanoTime();
        String amount = "99.00";

        ResponseEntity<String> response = callback("NO-SUCH-PAY", callbackNo, amount, "SUCCESS",
                sign("NO-SUCH-PAY", callbackNo, amount, "SUCCESS"));

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(bizCode(response)).isEqualTo(40400);
    }

    @Test
    @DisplayName("TC-PAY-014 回调交易状态非成功：返回 30001 且订单不变")
    void callback_tradeStatusNotSuccess() {
        String orderNo = createSyncOrder(USER_A, 1);
        String payNo = data(prepay(USER_A, orderNo)).path("payNo").asText();
        String callbackNo = "CB-FAIL-" + System.nanoTime();
        String amount = amountText("99.00", 1);

        ResponseEntity<String> response = callback(payNo, callbackNo, amount, "FAIL",
                sign(payNo, callbackNo, amount, "FAIL"));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(30001);
        assertThat(count("select status from seckill_order where order_no=?", orderNo)).isZero();
    }

    @Test
    @DisplayName("TC-PAY-015 订单已关闭后收到支付成功：自动退款，订单保持已关闭")
    void callback_afterClose_autoRefund() throws InterruptedException {
        setExperiment("sync", true, "2s");
        ResponseEntity<String> submitted = submit(USER_A, "close-pay-1", 1);
        assertOk(submitted);
        String orderNo = data(submitted).path("orderNo").asText();

        ResponseEntity<String> prepaid = prepay(USER_A, orderNo);
        assertOk(prepaid);
        String payNo = data(prepaid).path("payNo").asText();

        awaitOrderStatus(USER_A, orderNo, 4, Duration.ofSeconds(30));

        assertOk(gatewayPay(payNo));
        assertOk(gatewayNotify(payNo, 1));

        Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(count("select status from payment_order where pay_no=?", payNo)).isEqualTo(5));

        assertThat(count("select status from seckill_order where order_no=?", orderNo)).isEqualTo(4);
        assertThat(count("select count(*) from refund_order where pay_no=? and status=1", payNo)).isEqualTo(1);
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='CONFIRM'", orderNo))
                .isZero();
    }

    // ------------------------------------------------------------ 查单

    @Test
    @DisplayName("TC-PAY-016 本人查单成功")
    void query_ownerSuccess() {
        String payNo = createPaidPayment(USER_A);

        ResponseEntity<String> response = queryPay(USER_A, payNo);

        assertOk(response);
        assertThat(data(response).path("status").asInt()).isEqualTo(2);
        assertThat(data(response).path("payNo").asText()).isEqualTo(payNo);
    }

    @Test
    @DisplayName("TC-PAY-017 查询他人支付单：返回 403")
    void query_otherUser() {
        String payNo = createPaidPayment(USER_A);

        ResponseEntity<String> response = queryPay(USER_C, payNo);

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(bizCode(response)).isEqualTo(40300);
    }

    @Test
    @DisplayName("TC-PAY-018 查询不存在支付单：返回 404")
    void query_notFound() {
        ResponseEntity<String> response = queryPay(USER_A, "NO-SUCH-PAY");

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(bizCode(response)).isEqualTo(40400);
    }

    @Test
    @DisplayName("TC-PAY-019 回调丢失：主动查单补偿为已支付")
    void query_compensatesLostCallback() {
        String orderNo = createSyncOrder(USER_A, 1);
        String payNo = data(prepay(USER_A, orderNo)).path("payNo").asText();
        assertOk(gatewayPay(payNo));

        ResponseEntity<String> response = queryPay(USER_A, payNo);

        assertOk(response);
        assertThat(data(response).path("status").asInt()).isEqualTo(2);
        assertThat(count("select status from seckill_order where order_no=?", orderNo)).isEqualTo(1);
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='CONFIRM'", orderNo))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("TC-PAY-020 网关超时：查单返回当前状态而不报错")
    void query_gatewayTimeout() {
        String orderNo = createSyncOrder(USER_A, 1);
        String payNo = data(prepay(USER_A, orderNo)).path("payNo").asText();
        assertOk(gatewayPay(payNo));
        setFault("gateway.timeout", true);

        ResponseEntity<String> response = queryPay(USER_A, payNo);

        assertOk(response);
        assertThat(data(response).path("status").asInt()).isEqualTo(1);
        assertThat(count("select status from seckill_order where order_no=?", orderNo)).isZero();
    }

    // ------------------------------------------------------------ 退款

    @Test
    @DisplayName("TC-PAY-021 退款成功：回补额度但不回补库存")
    void refund_success() {
        String payNo = createPaidPayment(USER_A);
        String orderNo = jdbcTemplate.queryForObject(
                "select order_no from payment_order where pay_no=?", String.class, payNo);

        ResponseEntity<String> response = refund(USER_A, payNo);

        assertOk(response);
        assertThat(data(response).path("status").asInt()).isEqualTo(5);
        assertThat(count("select status from payment_order where pay_no=?", payNo)).isEqualTo(5);
        assertThat(count("select status from seckill_order where order_no=?", orderNo)).isEqualTo(6);
        assertThat(count("select count(*) from refund_order where pay_no=? and status=1", payNo)).isEqualTo(1);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(1);
        assertThat(count("select available from seckill_stock where activity_id=1")).isEqualTo(999);
        assertThat(jdbcTemplate.queryForObject(
                "select bought from seckill_user_quota where activity_id=1 and user_id=?", Integer.class, USER_A))
                .isZero();
    }

    @Test
    @DisplayName("TC-PAY-022 重复退款：幂等返回同一退款单，不重复写退款记录")
    void refund_repeat_isIdempotent() {
        String payNo = createPaidPayment(USER_A);
        assertOk(refund(USER_A, payNo));

        ResponseEntity<String> response = refund(USER_A, payNo);

        assertOk(response);
        assertThat(data(response).path("status").asInt()).isEqualTo(5);
        assertThat(count("select count(*) from refund_order where pay_no=?", payNo)).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-PAY-023 未支付订单退款：返回 30001")
    void refund_unpaid() {
        String orderNo = createSyncOrder(USER_A, 1);
        String payNo = data(prepay(USER_A, orderNo)).path("payNo").asText();

        ResponseEntity<String> response = refund(USER_A, payNo);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(30001);
    }

    @Test
    @DisplayName("TC-PAY-024 退款他人支付单：返回 403")
    void refund_otherUser() {
        String payNo = createPaidPayment(USER_A);

        ResponseEntity<String> response = refund(USER_C, payNo);

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(bizCode(response)).isEqualTo(40300);
    }

    @Test
    @DisplayName("TC-PAY-025 退款后额度恢复：可以再次下单")
    void refund_restoresQuotaForRePurchase() {
        String payNo = createPaidPayment(USER_A);
        assertOk(refund(USER_A, payNo));

        ResponseEntity<String> response = submit(USER_A, "after-refund-1", 1);

        assertOk(response);
        assertThat(data(response).path("status").asInt()).isEqualTo(2);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(2);
    }
}
