package com.seckilllab.order.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.id.SnowflakeIdGenerator;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.order.api.OrderService;
import com.seckilllab.order.api.dto.OrderStats;
import com.seckilllab.order.api.dto.OrderView;
import com.seckilllab.order.entity.SeckillOrder;
import com.seckilllab.order.mapper.SeckillOrderMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 订单服务实现（骨架）。
 */
@Service
public class DefaultOrderService implements OrderService {

    private final SeckillOrderMapper seckillOrderMapper;
    private final Clock clock;
    private final SnowflakeIdGenerator idGenerator;
    private final OrderCloseMessagePublisher closeMessagePublisher;

    public DefaultOrderService(SeckillOrderMapper seckillOrderMapper, Clock clock,
                               SnowflakeIdGenerator idGenerator,
                               OrderCloseMessagePublisher closeMessagePublisher) {
        this.seckillOrderMapper = seckillOrderMapper;
        this.clock = clock;
        this.idGenerator = idGenerator;
        this.closeMessagePublisher = closeMessagePublisher;
    }

    @Override
    public OrderView getOrder(long userId, String orderNo) {
        OrderView order = findOrderByNo(orderNo);
        if (order == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        if (order.getUserId() == null || order.getUserId() != userId) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查询他人订单");
        }
        return order;
    }

    @Override
    public OrderView findOrderByNo(String orderNo) {
        SeckillOrder order = seckillOrderMapper.selectOne(new LambdaQueryWrapper<SeckillOrder>()
                .eq(SeckillOrder::getOrderNo, orderNo));
        return order == null ? null : toView(order);
    }

    @Override
    public OrderView lockOrderByNo(String orderNo) {
        SeckillOrder order = seckillOrderMapper.selectByOrderNoForUpdate(orderNo);
        return order == null ? null : toView(order);
    }

    private OrderView toView(SeckillOrder order) {
        OrderView view = new OrderView();
        view.setOrderNo(order.getOrderNo());
        view.setUserId(order.getUserId());
        view.setActivityId(order.getActivityId());
        view.setQuantity(order.getQuantity());
        view.setAmount(order.getAmount());
        view.setStatus(order.getStatus());
        view.setPayDeadline(order.getPayDeadline());
        view.setPaidTime(order.getPaidTime());
        view.setCloseTime(order.getCloseTime());
        view.setCreatedAt(order.getCreatedAt());
        return view;
    }

    /**
     * 建单：sync（批次B）与异步消费者（批次C）共用，依靠 uk_request_id 保证请求级幂等。
     * 重复请求直接抛异常，让上层事务回滚，避免库存与额度被二次扣减。
     */
    @Override
    public String createOrder(String requestId, long userId, long activityId, int quantity, BigDecimal amount,
                              LocalDateTime payDeadline) {
        // 1. 已建单则拒绝重复落库，由调用方事务整体回滚
        SeckillOrder existing = findByRequestId(requestId);
        if (existing != null) {
            throw duplicate(existing, userId);
        }

        // 2. 生成订单号并插入待支付订单
        SeckillOrder order = new SeckillOrder();
        order.setOrderNo(idGenerator.nextOrderNo());
        order.setRequestId(requestId);
        order.setUserId(userId);
        order.setActivityId(activityId);
        order.setQuantity(quantity);
        order.setAmount(amount);
        order.setStatus(0);
        order.setPayDeadline(payDeadline);
        order.setCreatedAt(LocalDateTime.now(clock));
        try {
            seckillOrderMapper.insert(order);
            // 建单事务提交后投递延迟关单消息，事务回滚则不投递
            closeMessagePublisher.scheduleAfterCommit(order.getOrderNo(), payDeadline);
            return order.getOrderNo();
        } catch (DuplicateKeyException e) {
            // 3. 并发撞 uk_request_id：回查确认后同样按重复请求处理
            SeckillOrder existingOrder = findByRequestId(requestId);
            if (existingOrder == null) {
                throw e;
            }
            throw duplicate(existingOrder, userId);
        }
    }

    private SeckillOrder findByRequestId(String requestId) {
        return seckillOrderMapper.selectOne(new LambdaQueryWrapper<SeckillOrder>()
                .eq(SeckillOrder::getRequestId, requestId));
    }

    private BizException duplicate(SeckillOrder order, long userId) {
        if (order.getUserId() == null || order.getUserId() != userId) {
            return new BizException(ErrorCode.DUPLICATE_REQUEST, "请求号已被其他用户占用");
        }
        return new BizException(ErrorCode.DUPLICATE_REQUEST, "请求已处理，请勿重复提交");
    }

    @Override
    public boolean closeTimeoutOrder(String orderNo) {
        //查订单
        SeckillOrder order = seckillOrderMapper.selectOne(new LambdaQueryWrapper<SeckillOrder>()
                .eq(SeckillOrder::getOrderNo, orderNo));
        //订单是否存在
        if (order == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        //条件更新订单状态(条件为待支付状态，且订单超时)，0 行表示已支付/已关闭/未到期
        return seckillOrderMapper.closeTimeout(orderNo, LocalDateTime.now(clock)) == 1;
    }

    @Override
    public boolean markPaid(String orderNo, LocalDateTime paidTime) {
        return seckillOrderMapper.markPaid(orderNo, paidTime) == 1;
    }

    @Override
    public boolean markRefunding(String orderNo) {
        return seckillOrderMapper.markRefunding(orderNo) == 1;
    }

    @Override
    public boolean markRefunded(String orderNo) {
        return seckillOrderMapper.markRefunded(orderNo) == 1;
    }

    @Override
    public long countByActivity(long activityId) {
        return seckillOrderMapper.selectCount(new LambdaQueryWrapper<SeckillOrder>()
                .eq(SeckillOrder::getActivityId, activityId));
    }

    @Override
    public OrderStats statsByActivity(long activityId) {
        OrderStats stats = new OrderStats();
        stats.setTotalCount(countByActivity(activityId));
        stats.setTotalQuantity(seckillOrderMapper.sumQuantityByActivity(activityId));
        stats.setPaidQuantity(seckillOrderMapper.sumPaidQuantityByActivity(activityId));
        stats.setClosedQuantity(seckillOrderMapper.sumClosedQuantityByActivity(activityId));
        return stats;
    }
}
