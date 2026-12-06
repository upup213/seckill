# 秒杀交易系统（Seckill Lab）

> 高并发秒杀交易链路 + 可验证的质量保障体系。模块化单体实现，一套代码同时支撑**开发视角**（并发正确性）与**测试视角**（故障注入、压测、对账）。

![Java](https://img.shields.io/badge/Java-17-blue)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F)
![MySQL](https://img.shields.io/badge/MySQL-8-4479A1)
![Redis](https://img.shields.io/badge/Redis-7-DC382D)
![RabbitMQ](https://img.shields.io/badge/RabbitMQ-3.9-FF6600)
![Tests](https://img.shields.io/badge/API%20tests-86%2F86%20passed-brightgreen)
![Oversell](https://img.shields.io/badge/oversold-0-brightgreen)

## 实测数据

全部数据来自**单台 4C8G 云服务器 + 本地 k6 公网压测**，服务端 `/actuator/prometheus` 为性能口径，库存与订单以四方对账为准。

| 指标 | 结果 |
| --- | --- |
| 超卖数 / 库存误差 | **0 / 0**（24 轮压测 + 1000 并发专项） |
| 提交吞吐 | 1013–1716 QPS（同步 / 异步 / 是否前置校验四组对比） |
| 异步建单耗时（500 / 1000 并发） | 15.7 / 39.3 ms，较同步事务 50.0 / 120.5 ms 降低约 67% |
| 接口自动化 | **86 / 86 通过**（JUnit 5 + Testcontainers + Awaitility） |
| 手工用例 | 31 / 31 执行且通过（故障注入、死信、重启、磁盘满、长稳） |
| 缺陷 | 6 条（高 3 / 中 1 / 低 2），**全部修复并回归关闭** |
| 长稳 | 200 VU × 30 分钟：QPS 2488、失败率 0.057%、P95 57 ms、磁盘仅增长 26.8 MB |

## 1. 系统概览

秒杀的核心矛盾是「瞬时流量」与「库存正确性」。本项目的取舍是：

- **流量在入口被削平**：Redis Lua 原子预扣，把约 99% 的无效请求挡在缓存层，不打到数据库；
- **写操作异步化**：请求线程只做预扣与消息投递，订单由消费者写入，用 202 + 轮询承接结果；
- **正确性靠三道防线**：Redis 漏斗（快）、DB 条件更新（准）、唯一键（最终去重）；
- **最终一致可验证**：库存流水 + 四方对账接口，任何时刻都能算出差异。

## 2. 架构

```mermaid
flowchart LR
    C[客户端] -->|POST /api/seckill/orders| A[应用 8080]
    A -->|1 Lua 预扣库存/额度/幂等| R[(Redis)]
    A -->|2 落 seckill_request| M[(MySQL)]
    A -->|3 投递 order.create| Q[(RabbitMQ)]
    Q -->|4 消费者认领 0→1| W[建单消费者]
    W -->|5 条件扣减 available>=qty| M
    W -->|6 占额度 / 建单 / 写流水| M
    W -->|7 投递延迟关单消息| Q
    Q -->|TTL 到期 死信| X[关单消费者]
    X -->|回补库存与额度| M
    C -->|轮询 requestId| A
```

四条链路：

| 链路 | 说明 |
| --- | --- |
| 下单 | Redis 预扣 → 请求落库 → MQ → 建单 → 状态机 `0→1→2` |
| 超时关单 | TTL + 死信延迟消息 → 条件关单 → 回补库存与额度 |
| 支付 | 预支付 → Mock 网关 → 回调验签/幂等 → `CONFIRM` 流水 → 查单补偿 |
| 运维 | 预热、故障注入、实验开关、四方对账与修复 |

依赖方向单向，禁止循环：

```
bootstrap → seckill-service / order-service / pay-service → common
order-service → seckill-service
pay-service   → order-service / seckill-service
```

技术栈：Spring Boot 3.5、Java 17、MyBatis-Plus 3.5、MySQL 8、Redis 7（Lua 预扣 + AOF）、RabbitMQ 3（TTL + 死信 + publish confirm）、Docker Compose、k6、Micrometer。

## 3. 关键设计

### 3.1 不超卖的三道防线

1. **Redis Lua**：库存、用户额度、requestId 幂等在一次原子脚本内判断并扣减，拒绝的请求根本不进 DB；
2. **DB 条件更新**：`update seckill_stock set available=available-#{qty} where activity_id=? and available>=#{qty}`，影响行数为 0 即失败；额度同理；
3. **唯一键兜底**：`seckill_order.uk_request_id`、`stock_op_log.(biz_no, op_type)`，重复消息或重放只会失败一次。

三层叠加后，即使消息重复投递、消费者并发执行、reset 与在途请求交错，也不会出现负库存或重复订单。

### 3.2 异步落单的可靠性

消息持久化 + publisher confirm（300ms 超时、900ms 重试预算）+ 本地重试 + 熔断；消费失败按 `x-retry-count` 重投，超限进入死信；另有 30 秒定时补偿任务扫描长时间停留在"排队/建单中"的请求，置失败并回补 Redis。

请求状态机只前进不回退：`0 排队 → 1 建单中 → 2 成功 / 3 失败`。

### 3.3 超时关单

支付截止时间后 2 秒投递延迟消息（TTL + 死信）。消息若因时钟偏差早到，消费侧发现订单仍在待支付且未到截止时间，就按剩余时间重投，最多 3 次，避免"消息被 ACK 丢弃、订单永久待支付"。

### 3.4 支付幂等与 Mock 网关

本地 Mock 网关实现 `PayChannel` 接口，可主动制造重复回调、延迟回调、丢失回调、签名篡改与金额篡改；服务端做 HMAC 验签 + 金额比对 + `pay_callback_log` 幂等，回调丢失则由查单接口主动补偿。

### 3.5 四方对账与可观测

`GET /api/admin/reconcile` 同时比对 Redis 余量、DB 余量、订单数量、库存流水数量，输出 8 项差异与 `readyForStress` 闸门，恒等式包括：

```
total = available + sold
sold  = PRE_DECR - ROLLBACK
PRE_DECR 总量 = 订单件数     ROLLBACK 总量 = 已关闭件数     CONFIRM 总量 = 已支付件数
redisAvailable = dbAvailable - 在途请求件数
```

配合 10 个故障注入开关（Redis 宕机、MQ 发送失败、消费异常、回调重复/篡改/延迟等）与运行时实验开关（同步/异步、是否前置校验、关单延迟），可以复现问题、验证降级路径。

## 4. 快速开始

### 4.1 Docker Compose（推荐）

```bash
docker compose up -d          # MySQL + Redis + RabbitMQ + App
curl http://127.0.0.1:8080/actuator/health
```

初始化 SQL 按 `01/02/03` 顺序自动执行（建表、初始活动、1000 个压测用户）。默认数据：活动 1 单价 99.00、总库存 1000、限购 2；用户 1001 正常、1002 禁用。

```bash
# 预热活动
curl -s -X POST http://127.0.0.1:8080/api/admin/activity/1/preheat \
  -H "X-Admin-Token: test-admin-token"

# 提交秒杀（async 返回 202 + requestId）
curl -i -X POST http://127.0.0.1:8080/api/seckill/orders \
  -H "Content-Type: application/json" -H "X-User-Id: 1001" -H "X-Request-Id: demo-001" \
  -d '{"activityId":1,"quantity":1}'

# 查询结果
curl -s http://127.0.0.1:8080/api/seckill/requests/demo-001

# 四方对账
curl -s "http://127.0.0.1:8080/api/admin/reconcile?activityId=1" \
  -H "X-Admin-Token: test-admin-token"
```

### 4.2 本地 Maven

```bash
mvn -DskipTests package
java -jar bootstrap/target/bootstrap-1.0.0.jar
```

依赖本机 MySQL / Redis / RabbitMQ（`127.0.0.1` 默认端口），建表脚本见 `sql/`。

完整部署（云服务器、安全组、镜像构建、故障排查）见 [部署说明.md](部署说明.md)。

## 5. 接口一览（12 个：9 业务 + 3 运维）

| # | 方法 | 路径 | 说明 |
| --- | --- | --- | --- |
| 1 | POST | `/api/admin/activity/{id}/preheat` | 校验活动与库存并预热到 Redis，重复预热幂等 |
| 2 | POST | `/api/seckill/orders` | 提交秒杀；sync 返回 orderNo（200），async 返回 requestId（202） |
| 3 | GET | `/api/seckill/requests/{requestId}` | 请求状态：0 排队 / 1 建单中 / 2 成功 / 3 失败 |
| 4 | GET | `/api/orders/{orderNo}` | 订单详情 |
| 5 | POST | `/api/pay/prepay` | 预支付：拦截非待支付、已超时、重复预支付 |
| 6 | POST | `/api/pay/callback` | 支付回调：验签、金额校验、幂等、写 CONFIRM 流水 |
| 7 | GET | `/api/pay/{payNo}/query` | 查单，网关已成功而 DB 未更新时主动补偿 |
| 8 | POST | `/api/pay/refund` | 退款：渠道退款、状态机流转、额度回补、库存不回补 |
| 9 | GET | `/api/admin/reconcile` | 四方对账：差异明细 + `readyForStress` 闸门 |
| 10 | POST | `/api/admin/fault` | 故障注入开关，10 个可组合 |
| 11 | POST | `/api/admin/experiment` | 运行时切换 mode / precheck / closeDelay |
| 12 | POST | `/api/admin/experiment/reset` | 重置数据、库存归位、清 Redis 并重新预热 |

统一响应：`{code, message, data, traceId}`。业务接口需 `X-User-Id`（缺失 401、禁用 403），运维接口需 `X-Admin-Token`（`prod` profile 下整体关闭，返回 404）。

## 6. 测试与质量保障

### 6.1 压测矩阵（24 轮，3 轮取中位数）

| 组 | 场景 | 500 并发 QPS / P95 | 1000 并发 QPS / P95 | 结论 |
| --- | --- | --- | --- | --- |
| G1 | 同步 + 前置校验 | 1647 / 368ms | 1708 / 622ms | 基线 |
| G2 | 同步 + 无前置校验 | 1013 / 666ms | 1054 / 1058ms | 每请求都打 DB，吞吐降 38% |
| G3 | 异步 + 前置校验 | 1650 / 372ms | 1716 / 619ms | 写路径移出请求线程 |
| G4 | 异步 + 故障注入 | 291 / 266ms | 380 / 481ms | 熔断生效，库存完整回补 |

超卖专项：库存 1000、1000 并发、10 万次提交，最终订单 **1000**、`sold=1000`、`available=0`、四方差异全 0。

瓶颈结论：提交吞吐由 Redis 漏斗决定，与同步/异步无关；真正的差异在写路径（异步 39.3ms vs 同步 120.5ms）；**单行库存锁把建单上限压在约 130 单/秒**，需库存分桶才能进一步提升（属优化项，不影响不超卖结论）。

### 6.2 接口自动化

JUnit 5 + Testcontainers（自动拉起 MySQL / Redis / RabbitMQ）+ Awaitility，覆盖 9 个业务接口、5 个运维接口与三套状态机（请求 / 订单 / 支付）。

```bash
mvn -pl bootstrap -am verify                        # 全量 86 条
mvn -pl bootstrap -am verify -Dit.test=PayApiIT     # 只跑一组
```

设计要点：容器单例共享、每用例前恢复种子数据并通过对账闸门、测试库 `TZ=Asia/Shanghai` 与生产一致、无 Docker 时自动跳过而非失败。

### 6.3 测试文档

| 文档 | 内容 |
| --- | --- |
| [测试用例集.md](测试用例集.md) | 116 条用例（自动化 86、手工 30），状态机覆盖矩阵 |
| [压测报告.md](压测报告.md) | G1–G4 共 24 轮数据、指标口径、瓶颈分析、有效性威胁 |
| [缺陷清单.md](缺陷清单.md) | 6 条缺陷的现象 / 复现 / 根因 / 修复 / 回归 |
| [手工用例执行手册.md](手工用例执行手册.md) | 31 条手工用例命令、预期与执行记录 |
| [测试报告.md](测试报告.md) | 总测试结论、质量指标、遗留风险 |

6 条缺陷（全部已修复）：

| 编号 | 问题 | 级别 | 根因 |
| --- | --- | --- | --- |
| BUG-001 | 关单消息早到导致订单永不关闭 | 高 | 应用时钟与 Broker 到期判定存在偏差，未做宽限与重投 |
| BUG-002 | reset 与在途消费竞态产生脏数据 | 中 | 重置时队列仍有在途消息 |
| BUG-003 | 高并发下 32.8% 请求返回 503 | 高 | publisher confirm 50ms 超时过短，触发重试风暴 |
| BUG-004 | requestId 超长返回 500 | 低 | 入口未校验长度，DB 字段溢出被兜底为系统异常 |
| BUG-005 | 日志风暴写满 27GB 磁盘 | 高 | 预期业务拒绝按 WARN 打完整堆栈 + 容器日志无轮转 |
| BUG-006 | 未知路径返回 500 | 低 | `NoResourceFoundException` 落入通用异常分支 |

## 7. 项目结构

```
seckill-lab/
├── common/               统一响应/错误码、异常处理、雪花 ID、Clock、鉴权、
│                         幂等、实验开关、故障注入、Redis/Rabbit/MyBatis 配置、指标
├── seckill-service/      预热、Redis Lua 预扣、秒杀请求、库存与用户额度、补偿任务
├── order-service/        建单消费者、订单状态机、超时关单、订单查询
├── pay-service/          Mock 支付网关、支付单、回调、查单、退款、四方对账
├── bootstrap/            唯一启动类 + Controller + 配置 + 接口自动化测试
├── sql/                  建表、初始数据、压测用户
├── scripts/k6/           k6 压测脚本
├── docker-compose.yml    云端一键部署（含日志轮转与资源限额）
└── Dockerfile            多阶段构建
```

## 8. 设计文档

| 文档 | 内容 |
| --- | --- |
| [秒杀系统方案.md](秒杀系统方案.md) | 方案总览：定位、取舍、数据模型、批次实现与测试计划 |
| [接口时序图.md](接口时序图.md) | 12 个接口的时序与状态流转 |
| [幂等设计.md](幂等设计.md) | requestId、支付回调、退款、消息重投的幂等设计 |
| [部署说明.md](部署说明.md) | 云服务器部署、初始化顺序、容量与排查 |

## 9. 说明与边界

- **信任边界**：`X-User-Id` 为明文请求头，仅用于演示。生产应由网关完成身份签名并只在内网透传，应用不直接暴露公网。
- **支付为本地 Mock**：不接真实渠道，用于验证验签、幂等、补偿与退款状态机；换真实渠道只需新增 `PayChannel` 适配器。
- **单机验证**：压测与长稳均为单台 4C8G，未验证多实例与负载均衡下的库存一致性。
- **故障注入与实验开关仅限测试环境**：`prod` profile 下管理接口整体关闭。
