# 秒杀交易系统

基于 Spring Boot 的高并发秒杀交易系统。通过 Redis Lua 原子预扣、RabbitMQ 削峰与数据库条件扣减三层控制，在单机 4C8G 上支撑 1000 并发下单，保证库存不超卖、订单不重复、数据最终一致。

![Java](https://img.shields.io/badge/Java-17-blue)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F)
![MySQL](https://img.shields.io/badge/MySQL-8-4479A1)
![Redis](https://img.shields.io/badge/Redis-7-DC382D)
![RabbitMQ](https://img.shields.io/badge/RabbitMQ-3.9-FF6600)
![License](https://img.shields.io/badge/license-MIT-lightgrey)

## 功能特性

- **秒杀下单**：支持同步与异步两种落单模式，可运行时切换
- **库存控制**：Redis 预扣 + DB 条件扣减 + 订单唯一键，三层防超卖
- **限购**：一人 N 单，用户额度条件占用
- **订单生命周期**：待支付 / 已支付 / 已关闭 / 退款中 / 已退款，超时自动关单并回补库存
- **支付**：内置 Mock 支付网关，支持回调验签、金额校验、幂等处理、主动查单补偿与退款
- **库存流水**：预扣、回补、确认三类流水全量落库，支持任意时刻对账
- **活动预热**：活动与库存预热至 Redis，重复预热幂等

## 系统架构

```mermaid
flowchart LR
    C[客户端] -->|POST /api/seckill/orders| A[应用 8080]
    A -->|1 Lua 预扣库存/额度/幂等| R[(Redis)]
    A -->|2 落 seckill_request| M[(MySQL)]
    A -->|3 投递 order.create| Q[(RabbitMQ)]
    Q -->|4 消费者认领| W[建单消费者]
    W -->|5 条件扣减 available>=qty| M
    W -->|6 占额度 / 建单 / 写流水| M
    W -->|7 投递延迟关单消息| Q
    Q -->|TTL 到期转死信| X[关单消费者]
    X -->|回补库存与额度| M
    C -->|轮询 requestId| A
```

模块依赖单向，无循环：

```
bootstrap → seckill-service / order-service / pay-service → common
order-service → seckill-service
pay-service   → order-service / seckill-service
```

## 技术栈

| 组件 | 版本 | 用途 |
| --- | --- | --- |
| Java | 17 | 语言运行时（镜像使用 JDK 21） |
| Spring Boot | 3.5 | Web、事务、定时任务 |
| MyBatis-Plus | 3.5 | 常规 CRUD；库存扣减、额度占用、对账统计手写 SQL |
| MySQL | 8 | 库存、订单、流水等权威数据 |
| Redis | 7 | 活动缓存、库存预扣（Lua 原子脚本）、限购计数、幂等标记 |
| RabbitMQ | 3.9 | 异步建单、TTL + 死信延迟关单、publisher confirm |
| Docker Compose | — | 一键部署中间件与应用 |
| Micrometer | — | QPS、延迟、业务计时器指标 |

## 核心设计

### 1. 防超卖的三道防线

1. **Redis Lua**：库存、用户额度、requestId 幂等在一次原子脚本内判断并扣减，无效请求直接拒绝，不进入数据库；
2. **DB 条件更新**：`update seckill_stock set available = available - #{qty} where activity_id = ? and available >= #{qty}`，影响行数为 0 即扣减失败；额度占用同理；
3. **唯一键兜底**：`seckill_order.uk_request_id` 与 `stock_op_log.(biz_no, op_type)` 保证重复投递、请求重放只成功一次。

三层叠加后，即使消息重复消费、消费者并发执行，也不会产生负库存或重复订单。

### 2. 异步落单与消息可靠性

请求线程只做三件事：预扣 Redis、写秒杀请求、投递消息；订单创建交由消费者完成，接口返回 202 + `requestId`，客户端轮询结果。

可靠性保障：

- 消息持久化 + publisher confirm（300ms 超时、900ms 重试预算）+ 本地重试 + 熔断
- 消费失败按 `x-retry-count` 重投，超限进入死信队列
- 30 秒定时补偿任务扫描长时间停留在"排队 / 建单中"的请求，置失败并回补库存

请求状态机只前进不回退：`0 排队 → 1 建单中 → 2 成功 / 3 失败`。

### 3. 超时关单

订单创建后投递延迟消息（TTL + 死信），支付截止时间后 2 秒到期。若消息因时钟偏差早到，消费侧检测到订单仍在待支付且未到截止时间，按剩余时间重新投递，最多 3 次；关单与库存回补在同一事务内完成。

### 4. 支付幂等与补偿

Mock 网关实现 `PayChannel` 接口，可模拟正常支付、重复回调、延迟回调、回调丢失、签名篡改与金额篡改。服务端处理流程为：HMAC 验签 → 金额比对 → 回调日志 → 幂等记录 → 订单状态流转 → 写 `CONFIRM` 流水。回调丢失时由查单接口主动补偿，与回调共用同一套支付成功逻辑。

### 5. 库存流水与对账

所有库存变更都写 `stock_op_log`：

| 类型 | 含义 |
| --- | --- |
| `PRE_DECR` | 库存实际扣减 |
| `ROLLBACK` | 关单回补 |
| `CONFIRM` | 支付成功，标记成交终态（不改变数量） |

对账接口同时比对 Redis 余量、DB 余量、订单数量与流水数量，校验以下恒等式：

```
total = available + sold
sold  = PRE_DECR - ROLLBACK
PRE_DECR 总量 = 订单件数
ROLLBACK 总量 = 已关闭件数
CONFIRM  总量 = 已支付件数
redisAvailable = dbAvailable - 在途请求件数
```

## 快速开始

### Docker Compose

```bash
docker compose up -d
curl http://127.0.0.1:8080/actuator/health
```

初始化脚本按顺序自动执行（建表、初始活动、1000 个压测用户）。默认数据：活动 1 单价 99.00、总库存 1000、限购 2；用户 1001 正常、1002 禁用。

```bash
# 预热活动
curl -s -X POST http://127.0.0.1:8080/api/admin/activity/1/preheat \
  -H "X-Admin-Token: test-admin-token"

# 提交秒杀订单（异步模式返回 202 + requestId）
curl -i -X POST http://127.0.0.1:8080/api/seckill/orders \
  -H "Content-Type: application/json" -H "X-User-Id: 1001" -H "X-Request-Id: demo-001" \
  -d '{"activityId":1,"quantity":1}'

# 查询请求结果
curl -s http://127.0.0.1:8080/api/seckill/requests/demo-001

# 查询订单
curl -s http://127.0.0.1:8080/api/orders/{orderNo}

# 对账
curl -s "http://127.0.0.1:8080/api/admin/reconcile?activityId=1" \
  -H "X-Admin-Token: test-admin-token"
```

### 本地运行

```bash
mvn -DskipTests package
java -jar bootstrap/target/bootstrap-1.0.0.jar
```

依赖本机 MySQL / Redis / RabbitMQ（`127.0.0.1` 默认端口），建表与初始化数据见 `sql/` 目录。

完整部署（云服务器、安全组、镜像构建、容量配置、故障排查）见 [部署说明.md](部署说明.md)。

## 接口文档

| # | 方法 | 路径 | 说明 |
| --- | --- | --- | --- |
| 1 | POST | `/api/admin/activity/{id}/preheat` | 活动与库存预热到 Redis，重复预热幂等 |
| 2 | POST | `/api/seckill/orders` | 提交秒杀；sync 返回 orderNo（200），async 返回 requestId（202） |
| 3 | GET | `/api/seckill/requests/{requestId}` | 请求状态：0 排队 / 1 建单中 / 2 成功 / 3 失败 |
| 4 | GET | `/api/orders/{orderNo}` | 订单详情 |
| 5 | POST | `/api/pay/prepay` | 预支付，拦截非待支付、已超时与重复预支付 |
| 6 | POST | `/api/pay/callback` | 支付回调：验签、金额校验、幂等、写确认流水 |
| 7 | GET | `/api/pay/{payNo}/query` | 查单，网关成功而 DB 未更新时主动补偿 |
| 8 | POST | `/api/pay/refund` | 退款，额度回补、库存不回补 |
| 9 | GET | `/api/admin/reconcile` | 库存对账，返回差异明细 |
| 10 | POST | `/api/admin/fault` | 故障注入开关（测试环境） |
| 11 | POST | `/api/admin/experiment` | 运行时切换下单模式、是否前置校验、关单延迟 |
| 12 | POST | `/api/admin/experiment/reset` | 重置业务数据、库存归位、清缓存并重新预热 |

统一响应结构：`{code, message, data, traceId}`，`traceId` 贯穿日志便于定位。

身份与权限：

- 业务接口需要 `X-User-Id`，缺失返回 401，用户不存在或禁用返回 403
- 运维接口需要 `X-Admin-Token`，`prod` profile 下整体关闭（返回 404）
- 系统本身不实现登录注册，身份由上游网关透传

## 数据模型

| 表 | 作用 |
| --- | --- |
| `user_account` | 用户主体（昵称、状态） |
| `seckill_activity` | 活动元数据（起止时间、总库存、限购数、单价） |
| `seckill_stock` | 库存权威数据（总量 / 可用 / 已售） |
| `seckill_user_quota` | 用户在某活动的已购数量 |
| `seckill_request` | 秒杀请求的异步结果 |
| `seckill_order` | 秒杀订单与交易状态 |
| `stock_op_log` | 库存流水（预扣 / 回补 / 确认） |
| `payment_order` | 支付单 |
| `refund_order` | 退款单 |
| `pay_callback_log` | 支付回调原始报文与处理结果 |
| `idempotent_record` | 通用幂等记录 |

## 性能压测

压测环境：单台 4C8G 云服务器（Docker Compose 部署），k6 从本地经公网发起；性能数据以服务端 Prometheus 指标为准。

| 场景 | 并发 | 提交 QPS | 写入耗时 |
| --- | --- | --- | --- |
| 同步 + 前置校验 | 500 / 1000 | 1647 / 1708 | DB 事务 50.0 / 120.5 ms |
| 同步 + 无前置校验 | 500 / 1000 | 1013 / 1054 | 每请求打库，吞吐降 38% |
| 异步 + 前置校验 | 500 / 1000 | 1650 / 1716 | 异步建单 15.7 / 39.3 ms |
| 异步 + 故障注入 | 500 / 1000 | 291 / 380 | 熔断生效，库存完整回补 |

关键结论：

- 库存 1000、1000 并发、10 万次提交，最终订单数与库存扣减均为 1000，**超卖 0、库存误差 0**
- 提交吞吐由 Redis 漏斗决定，与同步 / 异步无关；异步的收益在写路径（39.3ms vs 120.5ms）
- 200 VU 持续 30 分钟：QPS 2488、失败率 0.057%、P95 57ms，无性能衰减
- 当前瓶颈是单行库存锁，建单上限约 130 单/秒；进一步扩展需要库存分桶

详细数据、指标口径与瓶颈分析见 [压测报告.md](压测报告.md)。

## 项目结构

```
seckill-lab/
├── common/               统一响应与错误码、异常处理、雪花 ID、Clock、鉴权、
│                         幂等、实验开关、故障注入、Redis/Rabbit/MyBatis 配置、指标
├── seckill-service/      活动预热、Redis Lua 预扣、秒杀请求、库存与用户额度、补偿任务
├── order-service/        建单消费者、订单状态机、超时关单、订单查询
├── pay-service/          Mock 支付网关、支付单、回调、查单、退款、对账
├── bootstrap/            启动类、Controller、配置文件
├── sql/                  建表、初始数据、压测用户脚本
├── scripts/k6/           k6 压测脚本
├── docker-compose.yml    一键部署（含资源限额与日志轮转）
└── Dockerfile            多阶段构建
```

## 文档

| 文档 | 内容 |
| --- | --- |
| [秒杀系统方案.md](秒杀系统方案.md) | 方案设计：技术选型、取舍、数据模型、实现计划 |
| [接口时序图.md](接口时序图.md) | 各接口时序与状态流转 |
| [幂等设计.md](幂等设计.md) | requestId、支付回调、退款、消息重投的幂等设计 |
| [部署说明.md](部署说明.md) | 部署步骤、初始化顺序、容量配置与排查 |
| [压测报告.md](压测报告.md) | 压测环境、数据、指标口径与瓶颈分析 |

## 说明

- **仅本地演示配置**：仓库中的数据库口令、MQ 账号、管理员令牌与支付密钥均为本地默认值，部署时通过环境变量覆盖。
- **支付为 Mock 实现**：不接真实渠道，用于演示验签、幂等、补偿与退款流程；接入真实渠道只需新增 `PayChannel` 适配器。
- **身份信任边界**：`X-User-Id` 为明文请求头，生产环境应由网关完成签名并只在内网透传，应用不直接暴露公网。
- **故障注入与实验开关**：仅用于本地验证，`prod` profile 下管理接口整体关闭。
