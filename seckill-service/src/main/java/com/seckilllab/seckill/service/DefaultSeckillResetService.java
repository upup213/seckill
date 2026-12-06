package com.seckilllab.seckill.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.config.RabbitConfig;
import com.seckilllab.seckill.api.SeckillResetService;
import com.seckilllab.seckill.api.dto.ResetSummary;
import com.seckilllab.seckill.entity.SeckillActivity;
import com.seckilllab.seckill.entity.SeckillStock;
import com.seckilllab.seckill.mapper.SeckillActivityMapper;
import com.seckilllab.seckill.mapper.SeckillStockMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 测试数据重置实现：清空 MQ 在途消息、业务表、重置库存与 Redis 缓存，并自动重新预热活动。
 */
@Slf4j
@Service
public class DefaultSeckillResetService implements SeckillResetService {

    /** 清理队列后等待在途消费事务提交，避免 reset 与消费者并发写入 */
    private static final long DRAIN_WAIT_MILLIS = 1000L;

    private static final List<String> QUEUES = List.of(
            RabbitConfig.ORDER_CREATE_QUEUE,
            RabbitConfig.ORDER_CREATE_DLQ,
            RabbitConfig.ORDER_CLOSE_DELAY_QUEUE,
            RabbitConfig.ORDER_CLOSE_QUEUE,
            RabbitConfig.ORDER_CLOSE_DLQ
    );

    private static final List<String> TABLES = List.of(
            "idempotent_record",
            "pay_callback_log",
            "refund_order",
            "payment_order",
            "stock_op_log",
            "seckill_order",
            "seckill_request",
            "seckill_user_quota"
    );

    private final JdbcTemplate jdbcTemplate;
    private final AmqpAdmin amqpAdmin;
    private final SeckillRedisService seckillRedisService;
    private final SeckillActivityMapper seckillActivityMapper;
    private final SeckillStockMapper seckillStockMapper;
    private final Clock clock;
    private final ZoneId appZone;

    public DefaultSeckillResetService(JdbcTemplate jdbcTemplate,
                                      AmqpAdmin amqpAdmin,
                                      SeckillRedisService seckillRedisService,
                                      SeckillActivityMapper seckillActivityMapper,
                                      SeckillStockMapper seckillStockMapper,
                                      Clock clock,
                                      ZoneId appZone) {
        this.jdbcTemplate = jdbcTemplate;
        this.amqpAdmin = amqpAdmin;
        this.seckillRedisService = seckillRedisService;
        this.seckillActivityMapper = seckillActivityMapper;
        this.seckillStockMapper = seckillStockMapper;
        this.clock = clock;
        this.appZone = appZone;
    }

    @Override
    public ResetSummary reset() {
        drainQueues();

        Map<String, Integer> deletedTables = new LinkedHashMap<>();
        for (String table : TABLES) {
            int deleted = jdbcTemplate.update("delete from " + table);
            deletedTables.put(table, deleted);
        }
        jdbcTemplate.update("update seckill_stock set available=total, sold=0, updated_at=now()");

        // 仅测试环境使用：生产环境禁止调用 keys() 命令
        boolean redisCleared = seckillRedisService.clearAllKeys();

        int preheated = preheatActiveActivities();

        ResetSummary summary = new ResetSummary();
        summary.setDeletedTables(deletedTables);
        summary.setRedisCleared(redisCleared);
        summary.setPreheated(preheated > 0);
        summary.setNote(preheated > 0
                ? "数据已重置，并自动预热 " + preheated + " 个活动"
                : "数据已重置，无可预热活动");
        return summary;
    }

    /**
     * 压测后队列可能积压大量未消费消息，必须先在途消息处理完再清库，否则消费者会把订单写回已清空的表。
     */
    private void drainQueues() {
        for (String queue : QUEUES) {
            try {
                amqpAdmin.purgeQueue(queue, true);
            } catch (Exception e) {
                log.warn("reset 清理队列失败 queue={}", queue, e);
            }
        }
        try {
            Thread.sleep(DRAIN_WAIT_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * reset 后业务表已清空，不存在在途请求，直接按 DB 当前库存重新预热。
     */
    private int preheatActiveActivities() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<SeckillActivity> activities = seckillActivityMapper.selectList(
                new LambdaQueryWrapper<SeckillActivity>()
                        .ne(SeckillActivity::getStatus, 2)
                        .gt(SeckillActivity::getEndAt, now));
        int preheated = 0;
        for (SeckillActivity activity : activities) {
            SeckillStock stock = seckillStockMapper.selectOne(new LambdaQueryWrapper<SeckillStock>()
                    .eq(SeckillStock::getActivityId, activity.getId()));
            if (stock == null) {
                continue;
            }
            Map<String, String> meta = Map.of(
                    "limitPerUser", String.valueOf(activity.getLimitPerUser()),
                    "startAt", String.valueOf(activity.getStartAt().atZone(appZone).toEpochSecond()),
                    "endAt", String.valueOf(activity.getEndAt().atZone(appZone).toEpochSecond())
            );
            Instant expireAt = activity.getEndAt().plusHours(1).atZone(appZone).toInstant();
            try {
                seckillRedisService.preheat(activity.getId(), meta, stock.getAvailable(), expireAt);
                preheated++;
            } catch (Exception e) {
                log.warn("reset 后自动预热失败 activityId={}", activity.getId(), e);
            }
        }
        return preheated;
    }
}
