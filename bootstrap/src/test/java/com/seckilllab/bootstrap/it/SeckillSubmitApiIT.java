package com.seckilllab.bootstrap.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 秒杀提交与请求查询接口用例。
 */
class SeckillSubmitApiIT extends AbstractApiIT {

    // ------------------------------------------------------------ 同步落单

    @Test
    @DisplayName("TC-SECKILL-001 同步提交成功：建单、扣库存、写 PRE_DECR 流水")
    void syncSubmit_success() {
        setExperiment("sync", true, "30m");
        String requestId = "sync-ok-1";
        ResponseEntity<String> response = submit(USER_A, requestId, 1);

        assertOk(response);
        JsonNode data = data(response);
        assertThat(data.path("status").asInt()).isEqualTo(2);
        assertThat(data.path("orderNo").asText()).isNotBlank();

        assertThat(count("select available from seckill_stock where activity_id=1")).isEqualTo(999);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(1);
        assertThat(count("select count(*) from seckill_order where request_id=?", requestId)).isEqualTo(1);
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='PRE_DECR'", requestId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("TC-SECKILL-002 同步模式同一 requestId 重放：返回重复请求且不重复扣库存")
    void syncSubmit_duplicateRequest() {
        setExperiment("sync", true, "30m");
        String requestId = "sync-dup-1";
        assertOk(submit(USER_A, requestId, 1));

        ResponseEntity<String> replay = submit(USER_A, requestId, 1);
        assertThat(replay.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(replay)).isEqualTo(20004);

        assertThat(count("select count(*) from seckill_order where request_id=?", requestId)).isEqualTo(1);
        assertThat(count("select available from seckill_stock where activity_id=1")).isEqualTo(999);
    }

    @Test
    @DisplayName("TC-SECKILL-003 同步模式售罄：返回 20001 且库存不为负")
    void syncSubmit_sellOut() {
        setStock(1);
        setExperiment("sync", true, "30m");

        assertOk(submit(USER_A, "sellout-1", 1));
        ResponseEntity<String> soldOut = submit(USER_C, "sellout-2", 1);

        assertThat(soldOut.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(soldOut)).isEqualTo(20001);
        assertThat(count("select available from seckill_stock where activity_id=1")).isEqualTo(0);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-SECKILL-004 同步模式超过限购：返回 20002")
    void syncSubmit_limitExceeded() {
        jdbcTemplate.update("update seckill_activity set limit_per_user = 1 where id = 1");
        preheat();
        setExperiment("sync", true, "30m");

        assertOk(submit(USER_A, "limit-1", 1));
        ResponseEntity<String> exceeded = submit(USER_A, "limit-2", 1);

        assertThat(exceeded.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(exceeded)).isEqualTo(20002);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-SECKILL-005 活动不存在：返回 20005")
    void syncSubmit_activityNotFound() {
        setExperiment("sync", false, "30m");
        ResponseEntity<String> response = submit(USER_A, "not-exist-1", 999L, 1);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(20005);
    }

    @Test
    @DisplayName("TC-SECKILL-006 活动未开始：返回 20003")
    void syncSubmit_activityNotStarted() {
        LocalDateTime now = appNow();
        jdbcTemplate.update("update seckill_activity set start_at = ?, end_at = ? where id = 1",
                now.plusHours(1), now.plusDays(1));
        preheat();
        setExperiment("sync", true, "30m");

        ResponseEntity<String> response = submit(USER_A, "not-start-1", 1);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(20003);
    }

    @Test
    @DisplayName("TC-SECKILL-007 活动未预热：返回 20003")
    void syncSubmit_notPreheated() {
        setExperiment("sync", true, "30m");
        stringRedisTemplate.delete("sk:{1}:stock");

        ResponseEntity<String> response = submit(USER_A, "not-preheat-1", 1);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(20003);
    }

    @Test
    @DisplayName("TC-SECKILL-008 购买数量为 0：返回 40000")
    void syncSubmit_quantityZero() {
        ResponseEntity<String> response = submit(USER_A, "qty-zero-1", 0);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(bizCode(response)).isEqualTo(40000);
    }

    @Test
    @DisplayName("TC-BOUND-002 requestId 超过 64 字符：返回 40000 且不落库")
    void syncSubmit_requestIdTooLong() {
        setExperiment("sync", true, "30m");
        String requestId = "x".repeat(100);

        ResponseEntity<String> response = submit(USER_A, requestId, 1);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(bizCode(response)).isEqualTo(40000);
        assertThat(count("select count(*) from seckill_order")).isZero();
        assertThat(count("select available from seckill_stock where activity_id=1")).isEqualTo(1000);
    }

    @Test
    @DisplayName("TC-SECKILL-009 缺少 activityId：返回 40000")
    void syncSubmit_missingActivityId() {
        ResponseEntity<String> response = post("/api/seckill/orders", Map.of("quantity", 1),
                userHeaders(USER_A, "missing-activity-1"));

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(bizCode(response)).isEqualTo(40000);
    }

    @Test
    @DisplayName("TC-SECKILL-010 缺少用户身份：返回 401")
    void syncSubmit_missingUserHeader() {
        ResponseEntity<String> response = post("/api/seckill/orders",
                Map.of("activityId", ACTIVITY_ID, "quantity", 1), Map.of("X-Request-Id", "no-user-1"));

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(bizCode(response)).isEqualTo(40100);
    }

    @Test
    @DisplayName("TC-SECKILL-011 禁用用户：返回 403")
    void syncSubmit_disabledUser() {
        ResponseEntity<String> response = submit(USER_B, "disabled-user-1", 1);

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(bizCode(response)).isEqualTo(40300);
    }

    @Test
    @DisplayName("TC-SECKILL-012 金额与支付截止时间由服务端计算")
    void syncSubmit_amountAndDeadline() {
        setExperiment("sync", true, "30m");
        String requestId = "amount-1";
        ResponseEntity<String> response = submit(USER_A, requestId, 2);
        assertOk(response);
        String orderNo = data(response).path("orderNo").asText();

        BigDecimal amount = jdbcTemplate.queryForObject(
                "select amount from seckill_order where order_no=?", BigDecimal.class, orderNo);
        LocalDateTime deadline = jdbcTemplate.queryForObject(
                "select pay_deadline from seckill_order where order_no=?", LocalDateTime.class, orderNo);

        assertThat(amount).isEqualByComparingTo(new BigDecimal("198.00"));
        LocalDateTime now = appNow();
        assertThat(deadline).isAfter(now.plusMinutes(25));
        assertThat(deadline).isBefore(now.plusMinutes(35));
    }

    @Test
    @DisplayName("TC-SECKILL-013 关闭 precheck 后同步落单仍不超卖")
    void syncSubmit_noPrecheck_keepsStockConsistent() {
        setStock(2);
        setExperiment("sync", false, "30m");

        int success = 0;
        int sellOut = 0;
        for (int i = 0; i < 5; i++) {
            ResponseEntity<String> response = submit(USER_C + i, "nopre-sync-" + i, 1);
            if (bizCode(response) == 0) {
                success++;
            } else if (bizCode(response) == 20001) {
                sellOut++;
            }
        }

        assertThat(success).isEqualTo(2);
        assertThat(sellOut).isEqualTo(3);
        assertThat(count("select available from seckill_stock where activity_id=1")).isEqualTo(0);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(2);
        assertThat(count("select count(*) from seckill_order where activity_id=1")).isEqualTo(2);
    }

    // ------------------------------------------------------------ 异步落单

    @Test
    @DisplayName("TC-SECKILL-014 异步提交返回 202，请求最终成功并建单")
    void asyncSubmit_success() {
        setExperiment("async", true, "30m");
        String requestId = "async-ok-1";
        ResponseEntity<String> response = submit(USER_A, requestId, 1);

        assertThat(response.getStatusCode().value()).isEqualTo(202);
        assertThat(data(response).path("status").asInt()).isEqualTo(0);

        awaitRequestStatus(USER_A, requestId, 2, Duration.ofSeconds(20));
        JsonNode request = data(getRequest(USER_A, requestId));
        assertThat(request.path("orderNo").asText()).isNotBlank();
        assertThat(count("select count(*) from stock_op_log where biz_no=? and op_type='PRE_DECR'", requestId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("TC-SECKILL-015 异步模式同一 requestId 重放：只产生一笔订单")
    void asyncSubmit_duplicateRequest() {
        setExperiment("async", true, "30m");
        String requestId = "async-dup-1";
        ResponseEntity<String> first = submit(USER_A, requestId, 1);
        ResponseEntity<String> replay = submit(USER_A, requestId, 1);

        assertThat(first.getStatusCode().value()).isEqualTo(202);
        assertThat(replay.getStatusCode().value()).isEqualTo(202);
        awaitRequestStatus(USER_A, requestId, 2, Duration.ofSeconds(20));

        assertThat(count("select count(*) from seckill_order where request_id=?", requestId)).isEqualTo(1);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-SECKILL-016 异步模式售罄：拒绝请求返回 20001")
    void asyncSubmit_sellOut() {
        setStock(1);
        setExperiment("async", true, "30m");

        assertThat(submit(USER_A, "async-sellout-1", 1).getStatusCode().value()).isEqualTo(202);
        ResponseEntity<String> soldOut = submit(USER_C, "async-sellout-2", 1);

        assertThat(soldOut.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(soldOut)).isEqualTo(20001);
    }

    @Test
    @DisplayName("TC-SECKILL-017 异步且关闭 precheck：库存不足时恰好一单成功，不超卖")
    void asyncSubmit_noPrecheck_insufficientStock() {
        setStock(1);
        setExperiment("async", false, "30m");

        assertThat(submit(USER_A, "nopre-async-1", 1).getStatusCode().value()).isEqualTo(202);
        assertThat(submit(USER_C, "nopre-async-2", 1).getStatusCode().value()).isEqualTo(202);

        awaitRequestSettled(USER_A, "nopre-async-1", Duration.ofSeconds(20));
        awaitRequestSettled(USER_C, "nopre-async-2", Duration.ofSeconds(20));

        int first = data(getRequest(USER_A, "nopre-async-1")).path("status").asInt();
        int second = data(getRequest(USER_C, "nopre-async-2")).path("status").asInt();
        assertThat(first + second).isEqualTo(5);
        assertThat(first).isIn(2, 3);
        assertThat(second).isIn(2, 3);

        String failedRequest = first == 3 ? "nopre-async-1" : "nopre-async-2";
        long failedUser = first == 3 ? USER_A : USER_C;
        assertThat(data(getRequest(failedUser, failedRequest)).path("failCode").asText())
                .isEqualTo("SELL_OUT");
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(1);
        assertThat(count("select count(*) from seckill_order where activity_id=1")).isEqualTo(1);
    }

    @Test
    @DisplayName("TC-SECKILL-018 异步且关闭 precheck：超限购时请求失败")
    void asyncSubmit_noPrecheck_limitExceeded() {
        jdbcTemplate.update("update seckill_activity set limit_per_user = 1 where id = 1");
        setExperiment("async", false, "30m");

        assertThat(submit(USER_A, "nopre-limit-1", 1).getStatusCode().value()).isEqualTo(202);
        awaitRequestStatus(USER_A, "nopre-limit-1", 2, Duration.ofSeconds(20));

        assertThat(submit(USER_A, "nopre-limit-2", 1).getStatusCode().value()).isEqualTo(202);
        awaitRequestStatus(USER_A, "nopre-limit-2", 3, Duration.ofSeconds(20));

        assertThat(data(getRequest(USER_A, "nopre-limit-2")).path("failCode").asText())
                .isEqualTo("LIMIT_EXCEEDED");
        assertThat(count("select sold from seckill_stock where activity_id=1")).isEqualTo(1);
    }

    // ------------------------------------------------------------ 请求查询

    @Test
    @DisplayName("TC-SECKILL-019 异步请求查询：返回状态与订单号")
    void requestQuery_ownerSuccess() {
        setExperiment("async", true, "30m");
        String requestId = "query-ok-1";
        assertThat(submit(USER_A, requestId, 1).getStatusCode().value()).isEqualTo(202);
        awaitRequestStatus(USER_A, requestId, 2, Duration.ofSeconds(20));

        JsonNode data = data(getRequest(USER_A, requestId));
        assertThat(data.path("requestId").asText()).isEqualTo(requestId);
        assertThat(data.path("orderNo").asText()).isNotBlank();
    }

    @Test
    @DisplayName("TC-SECKILL-020 查询不存在的请求：返回 404")
    void requestQuery_notFound() {
        ResponseEntity<String> response = getRequest(USER_A, "not-exist-request");

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(bizCode(response)).isEqualTo(40400);
    }

    @Test
    @DisplayName("TC-SECKILL-021 查询他人请求：返回 403")
    void requestQuery_otherUser() {
        setExperiment("async", true, "30m");
        String requestId = "query-other-1";
        assertThat(submit(USER_A, requestId, 1).getStatusCode().value()).isEqualTo(202);
        awaitRequestStatus(USER_A, requestId, 2, Duration.ofSeconds(20));

        ResponseEntity<String> response = getRequest(USER_C, requestId);

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(bizCode(response)).isEqualTo(40300);
    }

    @Test
    @DisplayName("TC-SECKILL-022 同步模式不落 seckill_request，请求查询返回 404")
    void requestQuery_syncModeNotPersisted() {
        setExperiment("sync", true, "30m");
        String requestId = "sync-no-request-1";
        assertOk(submit(USER_A, requestId, 1));

        ResponseEntity<String> response = getRequest(USER_A, requestId);

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(bizCode(response)).isEqualTo(40400);
    }

    @Test
    @DisplayName("TC-SECKILL-023 请求查询缺少用户身份：返回 401")
    void requestQuery_missingUser() {
        ResponseEntity<String> response = get("/api/seckill/requests/any", Map.of());

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(bizCode(response)).isEqualTo(40100);
    }
}
