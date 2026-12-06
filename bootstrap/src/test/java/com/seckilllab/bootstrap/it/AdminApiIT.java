package com.seckilllab.bootstrap.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 管理端接口用例：预热、实验开关、故障开关、对账、修复、重置。
 */
class AdminApiIT extends AbstractApiIT {

    @Test
    @DisplayName("TC-ADMIN-001 对账接口缺少管理员令牌：返回 401")
    void reconcile_missingToken() {
        ResponseEntity<String> response = get("/api/admin/reconcile?activityId=1", Map.of());

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(bizCode(response)).isEqualTo(40100);
    }

    @Test
    @DisplayName("TC-ADMIN-002 管理员令牌错误：返回 401")
    void reconcile_wrongToken() {
        ResponseEntity<String> response = get("/api/admin/reconcile?activityId=1",
                Map.of("X-Admin-Token", "wrong-token"));

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(bizCode(response)).isEqualTo(40100);
    }

    @Test
    @DisplayName("TC-ADMIN-003 预热成功：Redis 写入活动库存")
    void preheat_success() {
        stringRedisTemplate.delete("sk:{1}:stock");

        ResponseEntity<String> response = preheatRaw(ACTIVITY_ID);

        assertOk(response);
        assertThat(stringRedisTemplate.opsForValue().get("sk:{1}:stock")).isEqualTo("1000");
    }

    @Test
    @DisplayName("TC-ADMIN-004 预热不存在活动：返回 20005")
    void preheat_activityNotFound() {
        ResponseEntity<String> response = preheatRaw(999L);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(20005);
    }

    @Test
    @DisplayName("TC-ADMIN-005 存在在途请求时拒绝预热：返回 409")
    void preheat_inFlightRejected() {
        jdbcTemplate.update("insert into seckill_request (request_id, user_id, activity_id, quantity, status, "
                + "created_at, updated_at) values ('pending-preheat-1', 1001, 1, 1, 0, now(), now())");

        ResponseEntity<String> response = preheatRaw(ACTIVITY_ID);

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(bizCode(response)).isEqualTo(40900);
    }

    @Test
    @DisplayName("TC-ADMIN-006 活动已过期时拒绝预热：返回 20003")
    void preheat_endedActivity() {
        jdbcTemplate.update("update seckill_activity set end_at = date_sub(now(), interval 1 minute) where id = 1");

        ResponseEntity<String> response = preheatRaw(ACTIVITY_ID);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(20003);
    }

    @Test
    @DisplayName("TC-ADMIN-007 活动状态已结束：返回 20003")
    void preheat_statusEnded() {
        jdbcTemplate.update("update seckill_activity set status = 2 where id = 1");

        ResponseEntity<String> response = preheatRaw(ACTIVITY_ID);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(20003);
    }

    @Test
    @DisplayName("TC-ADMIN-008 实验开关切换同步/异步：提交返回码随之变化")
    void experiment_switchMode() {
        setExperiment("sync", true, "30m");
        ResponseEntity<String> syncSubmit = submit(USER_A, "mode-sync-1", 1);
        assertThat(syncSubmit.getStatusCode().value()).isEqualTo(200);
        assertOk(syncSubmit);

        setExperiment("async", true, "30m");
        ResponseEntity<String> asyncSubmit = submit(USER_C, "mode-async-1", 1);
        assertThat(asyncSubmit.getStatusCode().value()).isEqualTo(202);
    }

    @Test
    @DisplayName("TC-ADMIN-009 实验开关 mode 非法：返回 40000")
    void experiment_invalidMode() {
        ResponseEntity<String> response = post("/api/admin/experiment", Map.of("mode", "invalid"), adminHeaders());

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(bizCode(response)).isEqualTo(40000);
    }

    @Test
    @DisplayName("TC-ADMIN-010 实验开关 closeDelay 非法：返回 40000")
    void experiment_invalidCloseDelay() {
        ResponseEntity<String> response = post("/api/admin/experiment",
                Map.of("mode", "async", "precheckEnabled", true, "closeDelay", "10x"), adminHeaders());

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(bizCode(response)).isEqualTo(40000);
    }

    @Test
    @DisplayName("TC-ADMIN-011 实验开关 closeDelay 单位转换：90s 返回 PT1M30S")
    void experiment_closeDelayFormat() {
        ResponseEntity<String> response = post("/api/admin/experiment",
                Map.of("mode", "async", "precheckEnabled", true, "closeDelay", "90s"), adminHeaders());

        assertOk(response);
        assertThat(data(response).path("closeDelay").asText()).isEqualTo("PT1M30S");
    }

    @Test
    @DisplayName("TC-ADMIN-012 故障开关：切换后可查询到快照")
    void fault_toggleAndSnapshot() {
        assertOk(post("/api/admin/fault", Map.of("name", "db.slow", "enabled", true), adminHeaders()));

        ResponseEntity<String> snapshot = post("/api/admin/fault", null, adminHeaders());

        assertOk(snapshot);
        assertThat(data(snapshot).path("db.slow").asBoolean()).isTrue();
        assertThat(data(snapshot).path("mq.send.fail").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("TC-ADMIN-013 售出一单后对账：四方口径一致")
    void reconcile_afterSale_consistent() {
        createSyncOrder(USER_A, 1);

        JsonNode report = reconcile();

        assertThat(report.path("consistent").asBoolean()).isTrue();
        assertThat(report.path("orderCount").asLong()).isEqualTo(1);
        assertThat(report.path("dbSold").asInt()).isEqualTo(1);
        assertThat(report.path("dbAvailable").asInt()).isEqualTo(999);
        assertThat(report.path("preDecrQty").asLong()).isEqualTo(1);
        assertThat(report.path("redisAvailable").asInt()).isEqualTo(999);
        assertThat(report.path("differences").path("stockConserved").asLong()).isZero();
        assertThat(report.path("differences").path("redisMinusExpected").asLong()).isZero();
    }

    @Test
    @DisplayName("TC-ADMIN-014 人为篡改库存后对账：检出差异")
    void reconcile_detectsTamperedStock() {
        createSyncOrder(USER_A, 1);
        jdbcTemplate.update("update seckill_stock set sold = sold + 1 where activity_id = 1");

        JsonNode report = reconcile();

        assertThat(report.path("consistent").asBoolean()).isFalse();
        assertThat(report.path("differences").path("stockConserved").asLong()).isEqualTo(-1);
    }

    @Test
    @DisplayName("TC-ADMIN-015 对账修复：重建 Redis 库存后恢复一致")
    void repair_restoresRedisStock() {
        createSyncOrder(USER_A, 1);
        stringRedisTemplate.delete("sk:{1}:stock");

        JsonNode broken = reconcile();
        assertThat(broken.path("consistent").asBoolean()).isFalse();

        ResponseEntity<String> repaired = post("/api/admin/reconcile/repair?activityId=1", null, adminHeaders());

        assertOk(repaired);
        assertThat(data(repaired).path("consistent").asBoolean()).isTrue();
        assertThat(data(repaired).path("redisAvailable").asInt()).isEqualTo(999);
    }

    @Test
    @DisplayName("TC-ADMIN-016 重置数据：清空业务表并把库存恢复到初始值")
    void reset_clearsBusinessData() {
        createSyncOrder(USER_A, 1);
        assertThat(count("select count(*) from seckill_order")).isEqualTo(1);

        resetData();

        assertThat(count("select count(*) from seckill_order")).isZero();
        assertThat(count("select count(*) from seckill_request")).isZero();
        assertThat(count("select count(*) from stock_op_log")).isZero();
        assertThat(count("select available from seckill_stock where activity_id=1")).isEqualTo(1000);
        assertThat(count("select sold from seckill_stock where activity_id=1")).isZero();
        assertThat(reconcile().path("consistent").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("TC-ADMIN-017 对账接口缺少 activityId：返回 400")
    void reconcile_missingActivityId() {
        ResponseEntity<String> response = get("/api/admin/reconcile", adminHeaders());

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(bizCode(response)).isEqualTo(40000);
    }
}
