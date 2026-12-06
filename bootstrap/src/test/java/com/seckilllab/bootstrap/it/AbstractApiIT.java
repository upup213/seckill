package com.seckilllab.bootstrap.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 接口自动化基类：Testcontainers 拉起 MySQL / Redis / RabbitMQ，启动完整应用后通过 HTTP 调接口。
 *
 * <p>运行前提：本机或 CI 有可用的 Docker（Testcontainers）。无 Docker 时整组用例会被跳过。</p>
 * <p>端口约定：应用固定监听 18080，用于 Mock 支付渠道回调自投递。</p>
 */
@ExtendWith(DockerAvailableCondition.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
public abstract class AbstractApiIT {

    protected static final int APP_PORT = 18080;
    protected static final String BASE_URL = "http://127.0.0.1:" + APP_PORT;
    protected static final String ADMIN_TOKEN = "test-admin-token";
    protected static final long ACTIVITY_ID = 1L;
    protected static final long USER_A = 1001L;
    protected static final long USER_B = 1002L;
    protected static final long USER_C = 1003L;
    protected static final String MOCK_PAY_SECRET = "mock-pay-secret";
    protected static final ZoneId APP_ZONE = ZoneId.of("Asia/Shanghai");

    protected static final List<String> FAULTS = List.of(
            "redis.down", "db.slow", "mq.send.fail", "mq.consume.error",
            "order.create.fail", "order.create.slow", "pay.callback.repeat",
            "pay.callback.delay", "pay.callback.tamper", "gateway.timeout");

    /**
     * 单例容器：在静态块中启动，由 Ryuk 在 JVM 退出时统一回收。
     * 不使用 @Testcontainers 扩展，因为它会在每个测试类结束后停止静态容器，
     * 导致后续测试类复用已停止的容器而报 CannotGetJdbcConnection。
     */
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))
            .withDatabaseName("seckill")
            .withUsername("test")
            .withPassword("test")
            // 与生产 compose 保持一致，否则 NOW() 按 UTC 写入，应用按 Asia/Shanghai 解读会偏移 8 小时
            .withEnv("TZ", "Asia/Shanghai")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(sqlFile("schema.sql")),
                    "/docker-entrypoint-initdb.d/01-schema.sql")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(sqlFile("init-data.sql")),
                    "/docker-entrypoint-initdb.d/02-init-data.sql")
            .withCreateContainerCmdModifier(cmd ->
                    cmd.getHostConfig().withMemory(768L * 1024 * 1024));

    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379)
            .withCreateContainerCmdModifier(cmd ->
                    cmd.getHostConfig().withMemory(256L * 1024 * 1024));

    static final RabbitMQContainer RABBITMQ =
            new RabbitMQContainer(DockerImageName.parse("rabbitmq:3.9-management"))
                    .withCreateContainerCmdModifier(cmd ->
                            cmd.getHostConfig().withMemory(512L * 1024 * 1024));

    static {
        MYSQL.start();
        REDIS.start();
        RABBITMQ.start();
    }

    @DynamicPropertySource
    static void appProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.rabbitmq.host", RABBITMQ::getHost);
        registry.add("spring.rabbitmq.port", RABBITMQ::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBITMQ::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBITMQ::getAdminPassword);

        registry.add("server.port", () -> APP_PORT);
        registry.add("pay.mock.callback-url", () -> BASE_URL + "/api/pay/callback");
        registry.add("seckill.close-delay", () -> "30m");
        registry.add("fault.enabled", () -> true);
        registry.add("seckill.admin.token", () -> ADMIN_TOKEN);
        registry.add("logging.level.root", () -> "warn");
    }

    @Autowired
    protected TestRestTemplate restTemplate;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected StringRedisTemplate stringRedisTemplate;

    private static boolean usersSeeded;

    @BeforeEach
    void resetBaseline() {
        ensureUsers();
        clearFaults();
        restoreActivitySeed();
        resetData();
        setExperiment("async", true, "30m");
    }

    // ---------------------------------------------------------------- HTTP

    protected ResponseEntity<String> get(String path, Map<String, String> headers) {
        return exchange(HttpMethod.GET, path, null, headers);
    }

    protected ResponseEntity<String> post(String path, Object body, Map<String, String> headers) {
        return exchange(HttpMethod.POST, path, body, headers);
    }

    private ResponseEntity<String> exchange(HttpMethod method, String path, Object body,
                                            Map<String, String> headers) {
        HttpHeaders httpHeaders = new HttpHeaders();
        httpHeaders.setContentType(MediaType.APPLICATION_JSON);
        if (headers != null) {
            headers.forEach(httpHeaders::add);
        }
        return restTemplate.exchange(path, method, new HttpEntity<>(body, httpHeaders), String.class);
    }

    protected Map<String, String> userHeaders(long userId) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-User-Id", String.valueOf(userId));
        return headers;
    }

    protected Map<String, String> userHeaders(long userId, String requestId) {
        Map<String, String> headers = userHeaders(userId);
        headers.put("X-Request-Id", requestId);
        return headers;
    }

    protected Map<String, String> adminHeaders() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("X-Admin-Token", ADMIN_TOKEN);
        return headers;
    }

    protected JsonNode json(ResponseEntity<String> response) {
        try {
            return objectMapper.readTree(response.getBody());
        } catch (Exception e) {
            throw new IllegalStateException("响应不是合法 JSON: " + response.getBody(), e);
        }
    }

    protected int bizCode(ResponseEntity<String> response) {
        return json(response).path("code").asInt();
    }

    protected JsonNode data(ResponseEntity<String> response) {
        return json(response).path("data");
    }

    protected void assertOk(ResponseEntity<String> response) {
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(bizCode(response)).isEqualTo(0);
    }

    // ---------------------------------------------------------------- 业务接口

    protected ResponseEntity<String> submit(long userId, String requestId, int quantity) {
        return submit(userId, requestId, ACTIVITY_ID, quantity);
    }

    protected ResponseEntity<String> submit(long userId, String requestId, long activityId, int quantity) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("activityId", activityId);
        body.put("quantity", quantity);
        return post("/api/seckill/orders", body, userHeaders(userId, requestId));
    }

    protected ResponseEntity<String> getRequest(long userId, String requestId) {
        return get("/api/seckill/requests/" + requestId, userHeaders(userId));
    }

    protected ResponseEntity<String> getOrder(long userId, String orderNo) {
        return get("/api/orders/" + orderNo, userHeaders(userId));
    }

    protected ResponseEntity<String> prepay(long userId, String orderNo) {
        return post("/api/pay/prepay", Map.of("orderNo", orderNo), userHeaders(userId));
    }

    protected ResponseEntity<String> queryPay(long userId, String payNo) {
        return get("/api/pay/" + payNo + "/query", userHeaders(userId));
    }

    protected ResponseEntity<String> refund(long userId, String payNo) {
        return post("/api/pay/refund", Map.of("payNo", payNo), userHeaders(userId));
    }

    protected ResponseEntity<String> gatewayPay(String payNo) {
        return post("/api/admin/mock-gateway/" + payNo + "/pay", null, adminHeaders());
    }

    protected ResponseEntity<String> gatewayNotify(String payNo, int times) {
        return post("/api/admin/mock-gateway/" + payNo + "/notify",
                Map.of("times", times), adminHeaders());
    }

    protected ResponseEntity<String> gatewayNotify(String payNo, int times,
                                                   boolean tamperSign, boolean tamperAmount) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("times", times);
        body.put("tamperSign", tamperSign);
        body.put("tamperAmount", tamperAmount);
        return post("/api/admin/mock-gateway/" + payNo + "/notify", body, adminHeaders());
    }

    protected ResponseEntity<String> callback(String payNo, String callbackNo, String amount,
                                              String tradeStatus, String sign) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("payNo", payNo);
        body.put("callbackNo", callbackNo);
        body.put("amount", new BigDecimal(amount));
        body.put("tradeStatus", tradeStatus);
        body.put("sign", sign);
        return post("/api/pay/callback", body, null);
    }

    protected String sign(String payNo, String callbackNo, String amount, String tradeStatus) {
        String canonical = payNo + "|" + callbackNo + "|" + amount + "|" + tradeStatus;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(MOCK_PAY_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("计算回调签名失败", e);
        }
    }

    protected String amountText(String price, int quantity) {
        return new BigDecimal(price).multiply(BigDecimal.valueOf(quantity))
                .setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    // ---------------------------------------------------------------- 管理接口

    protected void resetData() {
        assertOk(post("/api/admin/experiment/reset", null, adminHeaders()));
    }

    protected void preheat() {
        assertOk(post("/api/admin/activity/" + ACTIVITY_ID + "/preheat", null, adminHeaders()));
    }

    protected ResponseEntity<String> preheatRaw(long activityId) {
        return post("/api/admin/activity/" + activityId + "/preheat", null, adminHeaders());
    }

    protected void setExperiment(String mode, boolean precheckEnabled, String closeDelay) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mode", mode);
        body.put("precheckEnabled", precheckEnabled);
        if (closeDelay != null) {
            body.put("closeDelay", closeDelay);
        }
        assertOk(post("/api/admin/experiment", body, adminHeaders()));
    }

    protected void setFault(String name, boolean enabled) {
        assertOk(post("/api/admin/fault", Map.of("name", name, "enabled", enabled), adminHeaders()));
    }

    protected void clearFaults() {
        for (String fault : FAULTS) {
            setFault(fault, false);
        }
    }

    protected JsonNode reconcile() {
        ResponseEntity<String> response = get("/api/admin/reconcile?activityId=" + ACTIVITY_ID, adminHeaders());
        assertOk(response);
        return data(response);
    }

    // ---------------------------------------------------------------- 常用编排

    /** 同步模式建单，返回订单号。 */
    protected String createSyncOrder(long userId, int quantity) {
        setExperiment("sync", true, "30m");
        String requestId = "sync-" + userId + "-" + System.nanoTime();
        ResponseEntity<String> response = submit(userId, requestId, quantity);
        assertOk(response);
        assertThat(data(response).path("status").asInt()).isEqualTo(2);
        String orderNo = data(response).path("orderNo").asText();
        assertThat(orderNo).isNotBlank();
        return orderNo;
    }

    /** 异步模式提交并等待建单成功，返回订单号。 */
    protected String createAsyncOrder(long userId, int quantity) {
        setExperiment("async", true, "30m");
        String requestId = "async-" + userId + "-" + System.nanoTime();
        ResponseEntity<String> response = submit(userId, requestId, quantity);
        assertThat(response.getStatusCode().value()).isEqualTo(202);
        awaitRequestStatus(userId, requestId, 2, Duration.ofSeconds(20));
        String orderNo = data(getRequest(userId, requestId)).path("orderNo").asText();
        assertThat(orderNo).isNotBlank();
        return orderNo;
    }

    /** 建单 + 预支付 + 渠道付款 + 回调，等待订单已支付，返回 payNo。 */
    protected String createPaidPayment(long userId) {
        String orderNo = createSyncOrder(userId, 1);
        ResponseEntity<String> prepayResponse = prepay(userId, orderNo);
        assertOk(prepayResponse);
        String payNo = data(prepayResponse).path("payNo").asText();
        assertOk(gatewayPay(payNo));
        assertOk(gatewayNotify(payNo, 1));
        awaitOrderStatus(userId, orderNo, 1, Duration.ofSeconds(15));
        return payNo;
    }

    // ---------------------------------------------------------------- 轮询与数据

    protected void awaitRequestStatus(long userId, String requestId, int expected, Duration timeout) {
        Awaitility.await().atMost(timeout).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            ResponseEntity<String> response = getRequest(userId, requestId);
            assertThat(bizCode(response)).isEqualTo(0);
            assertThat(data(response).path("status").asInt()).isEqualTo(expected);
        });
    }

    /** 等待请求离开排队/建单中状态（成功或失败均可）。 */
    protected void awaitRequestSettled(long userId, String requestId, Duration timeout) {
        Awaitility.await().atMost(timeout).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            ResponseEntity<String> response = getRequest(userId, requestId);
            assertThat(bizCode(response)).isEqualTo(0);
            assertThat(data(response).path("status").asInt()).isIn(2, 3);
        });
    }

    protected void awaitOrderStatus(long userId, String orderNo, int expected, Duration timeout) {
        Awaitility.await().atMost(timeout).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> {
            ResponseEntity<String> response = getOrder(userId, orderNo);
            assertThat(bizCode(response)).isEqualTo(0);
            assertThat(data(response).path("status").asInt()).isEqualTo(expected);
        });
    }

    protected void awaitPaymentStatus(String payNo, int expected, Duration timeout) {
        Awaitility.await().atMost(timeout).pollInterval(Duration.ofMillis(200)).untilAsserted(() ->
                assertThat(count("select status from payment_order where pay_no=?", payNo))
                        .isEqualTo(expected));
    }

    protected int count(String sql, Object... args) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    protected void restoreActivitySeed() {
        LocalDateTime now = appNow();
        jdbcTemplate.update("update seckill_activity set start_at = ?, end_at = ?, status = 1, "
                + "total = 1000, price = 99.00, limit_per_user = 2 where id = 1",
                now.minusHours(1), now.plusDays(1));
        jdbcTemplate.update("update seckill_stock set total = 1000, available = 1000, sold = 0 "
                + "where activity_id = 1");
    }

    /** 应用时区的当前时间；测试 JVM 与容器的系统时区可能不同，时间断言统一用它。 */
    protected LocalDateTime appNow() {
        return LocalDateTime.now(APP_ZONE);
    }

    /** 造 1001–1200 测试用户，只执行一次；1002 由初始化脚本置为禁用，INSERT IGNORE 不会覆盖。 */
    private void ensureUsers() {
        if (usersSeeded) {
            return;
        }
        jdbcTemplate.update("insert ignore into user_account (id, username, nickname, status, created_at) "
                + "with recursive seq as (select 1001 as n union all select n + 1 from seq where n < 1200) "
                + "select n, concat('u', n), concat('用户', n), 0, now() from seq");
        usersSeeded = true;
    }

    /** 修改库存并把新库存同步到 Redis。 */
    protected void setStock(int total) {
        jdbcTemplate.update("update seckill_stock set total = ?, available = ?, sold = 0 "
                + "where activity_id = 1", total, total);
        preheat();
    }

    private static String sqlFile(String name) {
        Path moduleRelative = Path.of("..", "sql", name).toAbsolutePath().normalize();
        if (Files.exists(moduleRelative)) {
            return moduleRelative.toString();
        }
        Path rootRelative = Path.of("sql", name).toAbsolutePath().normalize();
        if (Files.exists(rootRelative)) {
            return rootRelative.toString();
        }
        throw new IllegalStateException("找不到 SQL 脚本 " + name + "，请从模块目录或仓库根目录运行测试");
    }
}
