package com.seckilllab.bootstrap.it;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 并发一致性用例：不超卖、请求幂等、预支付幂等、回调幂等。
 */
class ConcurrencyIT extends AbstractApiIT {

    @Test
    @DisplayName("TC-CONC-001 同步无 precheck：50 并发抢 10 件库存，恰好 10 单成功")
    void syncNoPrecheck_noOversell() throws Exception {
        setStock(10);
        setExperiment("sync", false, "30m");

        List<ResponseEntity<String>> results = runConcurrently(50,
                index -> submit(USER_C + index, "conc-sync-" + index, 1));

        long success = results.stream().filter(response -> bizCode(response) == 0).count();
        long sellOut = results.stream().filter(response -> bizCode(response) == 20001).count();

        assertThat(success).isEqualTo(10);
        assertThat(sellOut).isEqualTo(40);
        assertThat(count("select count(*) from seckill_order where activity_id=1")).isEqualTo(10);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(10);
        assertThat(count("select available from seckill_stock where activity_id=1")).isZero();
    }

    @Test
    @DisplayName("TC-CONC-002 同步并发重放同一 requestId：只落一单")
    void syncDuplicateRequestId_onlyOneOrder() throws Exception {
        setExperiment("sync", true, "30m");
        String requestId = "conc-dup-sync-1";

        List<ResponseEntity<String>> results = runConcurrently(20,
                index -> submit(USER_A, requestId, 1));

        long success = results.stream().filter(response -> bizCode(response) == 0).count();
        long duplicate = results.stream().filter(response -> bizCode(response) == 20004).count();

        assertThat(success).isEqualTo(1);
        assertThat(duplicate).isEqualTo(19);
        assertThat(count("select count(*) from seckill_order where request_id=?", requestId)).isEqualTo(1);
        assertThat(count("select available from seckill_stock where activity_id=1")).isEqualTo(999);
    }

    @Test
    @DisplayName("TC-CONC-003 异步无 precheck：30 并发抢 5 件库存，恰好 5 单成功")
    void asyncNoPrecheck_noOversell() throws Exception {
        setStock(5);
        setExperiment("async", false, "30m");

        List<ResponseEntity<String>> results = runConcurrently(30,
                index -> submit(USER_C + index, "conc-async-" + index, 1));

        assertThat(results).allSatisfy(response ->
                assertThat(response.getStatusCode().value()).isEqualTo(202));

        Awaitility.await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(300))
                .untilAsserted(() -> assertThat(count(
                        "select count(*) from seckill_request where request_id like 'conc-async-%' "
                                + "and status in (2, 3)")).isEqualTo(30));

        assertThat(count("select count(*) from seckill_order where activity_id=1")).isEqualTo(5);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(5);
        assertThat(count("select available from seckill_stock where activity_id=1")).isZero();
        assertThat(count("select count(*) from seckill_request where request_id like 'conc-async-%' "
                + "and status = 2")).isEqualTo(5);
        assertThat(count("select count(*) from seckill_request where request_id like 'conc-async-%' "
                + "and status = 3 and fail_code = 'SELL_OUT'")).isEqualTo(25);
    }

    @Test
    @DisplayName("TC-CONC-004 异步并发重放同一 requestId：只落一单")
    void asyncDuplicateRequestId_onlyOneOrder() throws Exception {
        setExperiment("async", true, "30m");
        String requestId = "conc-dup-async-1";

        List<ResponseEntity<String>> results = runConcurrently(20,
                index -> submit(USER_A, requestId, 1));

        assertThat(results).allSatisfy(response ->
                assertThat(response.getStatusCode().value()).isEqualTo(202));
        awaitRequestStatus(USER_A, requestId, 2, Duration.ofSeconds(30));

        assertThat(count("select count(*) from seckill_order where request_id=?", requestId)).isEqualTo(1);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-CONC-005 并发预支付同一订单：只生成一张支付单")
    void prepayParallel_onlyOnePaymentOrder() throws Exception {
        String orderNo = createSyncOrder(USER_A, 1);

        List<ResponseEntity<String>> results = runConcurrently(10, index -> prepay(USER_A, orderNo));

        long success = results.stream().filter(response -> bizCode(response) == 0).count();
        long duplicate = results.stream().filter(response -> bizCode(response) == 20004).count();

        assertThat(success).isEqualTo(1);
        assertThat(duplicate).isEqualTo(9);
        assertThat(count("select count(*) from payment_order where order_no=?", orderNo)).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-CONC-006 并发投递同一回调：只确认一次")
    void callbackParallel_sameCallbackNo() throws Exception {
        String orderNo = createSyncOrder(USER_A, 1);
        String payNo = data(prepay(USER_A, orderNo)).path("payNo").asText();
        assertOk(gatewayPay(payNo));
        String callbackNo = "CB-CONC-1";
        String amount = amountText("99.00", 1);
        String sign = sign(payNo, callbackNo, amount, "SUCCESS");

        List<ResponseEntity<String>> results = runConcurrently(5,
                index -> callback(payNo, callbackNo, amount, "SUCCESS", sign));

        assertThat(results).allSatisfy(response -> assertThat(bizCode(response)).isZero());
        assertThat(count("select status from payment_order where pay_no=?", payNo)).isEqualTo(2);
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='CONFIRM'", orderNo))
                .isEqualTo(1);
        assertThat(count("select count(*) from pay_callback_log where pay_no=?", payNo)).isEqualTo(1);
    }

    private List<ResponseEntity<String>> runConcurrently(int threads, IntFunction<ResponseEntity<String>> action)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ResponseEntity<String>>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(30, TimeUnit.SECONDS);
                    return action.apply(index);
                }));
            }
            ready.await(30, TimeUnit.SECONDS);
            start.countDown();

            List<ResponseEntity<String>> results = new ArrayList<>();
            for (Future<ResponseEntity<String>> future : futures) {
                results.add(future.get(90, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
