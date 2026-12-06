package com.seckilllab.order.api;

import com.seckilllab.order.api.dto.OrderStats;
import com.seckilllab.order.api.dto.OrderView;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 订单服务。
 */
public interface OrderService {

    OrderView getOrder(long userId, String orderNo);

    OrderView findOrderByNo(String orderNo);

    /**
     * 预支付专用：锁定订单行直到事务结束，串行化重复预支付检查。
     */
    OrderView lockOrderByNo(String orderNo);

    String createOrder(String requestId, long userId, long activityId, int quantity, BigDecimal amount,
                       LocalDateTime payDeadline);

    boolean closeTimeoutOrder(String orderNo);

    /**
     * 支付成功：待支付 → 已支付；影响行数 0 表示已支付/已关闭。
     */
    boolean markPaid(String orderNo, LocalDateTime paidTime);

    /**
     * 发起退款：已支付 → 退款中。
     */
    boolean markRefunding(String orderNo);

    /**
     * 退款完成：退款中 → 已退款。
     */
    boolean markRefunded(String orderNo);

    long countByActivity(long activityId);

    /**
     * 四方对账用：按活动汇总订单数量。
     */
    OrderStats statsByActivity(long activityId);
}
