package com.seckilllab.pay.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.id.SnowflakeIdGenerator;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.order.api.OrderService;
import com.seckilllab.order.api.dto.OrderView;
import com.seckilllab.pay.channel.PayChannel;
import com.seckilllab.pay.entity.PaymentOrder;
import com.seckilllab.pay.entity.RefundOrder;
import com.seckilllab.pay.mapper.PaymentOrderMapper;
import com.seckilllab.pay.mapper.RefundOrderMapper;
import com.seckilllab.seckill.api.StockConfirmService;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 支付成功处理（回调与主动查单共用）：支付单置成功、订单置已支付、写 CONFIRM 流水。
 */
@Service
public class PaySuccessService {

    @Resource
    private PaymentOrderMapper paymentOrderMapper;
    @Resource
    private RefundOrderMapper refundOrderMapper;
    @Resource
    private OrderService orderService;
    @Resource
    private StockConfirmService stockConfirmService;
    @Resource
    private PayChannel payChannel;
    @Resource
    private SnowflakeIdGenerator idGenerator;
    @Resource
    private Clock clock;

    /**
     * 返回 false 表示支付单已成功/已退款，无需重复处理。
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean markPaid(String payNo) {
        PaymentOrder paymentOrder = paymentOrderMapper.selectOne(new LambdaQueryWrapper<PaymentOrder>()
                .eq(PaymentOrder::getPayNo, payNo));
        if (paymentOrder == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在");
        }
        if (paymentOrder.getStatus() != null && paymentOrder.getStatus() == 2) {
            return false;
        }
        OrderView order = orderService.findOrderByNo(paymentOrder.getOrderNo());
        if (order == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "订单不存在");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        if (paymentOrderMapper.markSuccess(payNo, now) == 0) {
            return false;
        }
        boolean paid = orderService.markPaid(order.getOrderNo(), now);
        if (paid) {
            stockConfirmService.confirm(order.getOrderNo(), order.getActivityId(),
                    order.getUserId(), order.getQuantity());
        } else {
            // 关单与支付并发：订单已关闭时不再改已支付，支付款原路退回
            OrderView latest = orderService.findOrderByNo(order.getOrderNo());
            if (latest != null && latest.getStatus() != null && latest.getStatus() == 4) {
                autoRefund(payNo, paymentOrder, now);
            }
        }
        return true;
    }

    /**
     * 订单已关闭后收到支付成功：原路退款，补一条退款单；库存与额度已在关单时回补。
     */
    private void autoRefund(String payNo, PaymentOrder paymentOrder, LocalDateTime now) {
        String refundNo = idGenerator.nextRefundNo();
        RefundOrder refundOrder = new RefundOrder();
        refundOrder.setRefundNo(refundNo);
        refundOrder.setPayNo(payNo);
        refundOrder.setOrderNo(paymentOrder.getOrderNo());
        refundOrder.setAmount(paymentOrder.getAmount());
        refundOrder.setStatus(1);
        refundOrder.setCreatedAt(now);
        refundOrder.setUpdatedAt(now);
        try {
            refundOrderMapper.insert(refundOrder);
        } catch (DuplicateKeyException e) {
            // 已存在退款单：退款状态以支付单为准，这里不再重复写入
        }
        payChannel.refund(refundNo, payNo, paymentOrder.getAmount());
        paymentOrderMapper.markRefunding(payNo, now);
        paymentOrderMapper.markRefunded(payNo, now);
    }
}
