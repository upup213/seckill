package com.seckilllab.pay.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.id.SnowflakeIdGenerator;
import com.seckilllab.common.result.ErrorCode;
import com.seckilllab.order.api.OrderService;
import com.seckilllab.order.api.dto.OrderView;
import com.seckilllab.pay.api.dto.RefundResult;
import com.seckilllab.pay.channel.PayChannel;
import com.seckilllab.pay.entity.PaymentOrder;
import com.seckilllab.pay.entity.RefundOrder;
import com.seckilllab.pay.mapper.PaymentOrderMapper;
import com.seckilllab.pay.mapper.RefundOrderMapper;
import com.seckilllab.seckill.api.SeckillQuotaService;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 退款事务：写退款单 → 渠道退款 → 支付单/订单状态流转 → 额度回补；库存不回补。
 */
@Service
public class PayRefundTxService {

    @Resource
    private PaymentOrderMapper paymentOrderMapper;
    @Resource
    private RefundOrderMapper refundOrderMapper;
    @Resource
    private OrderService orderService;
    @Resource
    private SeckillQuotaService seckillQuotaService;
    @Resource
    private PayChannel payChannel;
    @Resource
    private SnowflakeIdGenerator idGenerator;
    @Resource
    private Clock clock;

    @Transactional(rollbackFor = Exception.class)
    public RefundResult refund(long userId, String payNo) {
        PaymentOrder paymentOrder = paymentOrderMapper.selectOne(new LambdaQueryWrapper<PaymentOrder>()
                .eq(PaymentOrder::getPayNo, payNo));
        if (paymentOrder == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "支付单不存在");
        }
        OrderView order = orderService.findOrderByNo(paymentOrder.getOrderNo());
        if (order == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "订单不存在");
        }
        if (order.getUserId() == null || order.getUserId() != userId) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权退款他人支付单");
        }

        if (paymentOrder.getStatus() != null && paymentOrder.getStatus() == 5) {
            RefundOrder existing = refundOrderMapper.selectOne(new LambdaQueryWrapper<RefundOrder>()
                    .eq(RefundOrder::getPayNo, payNo));
            String refundNo = existing == null ? "RF" + payNo : existing.getRefundNo();
            return refundResult(refundNo, payNo, 5);
        }
        if (paymentOrder.getStatus() != null && paymentOrder.getStatus() == 4) {
            throw new BizException(ErrorCode.CONFLICT, "退款处理中，请勿重复提交");
        }
        if (paymentOrder.getStatus() == null || paymentOrder.getStatus() != 2) {
            throw new BizException(ErrorCode.PAY_FAILED, "支付单当前状态不允许退款");
        }
        if (order.getStatus() == null || order.getStatus() != 1) {
            throw new BizException(ErrorCode.PAY_FAILED, "订单当前状态不允许退款");
        }

        LocalDateTime now = LocalDateTime.now(clock);
        String refundNo = idGenerator.nextRefundNo();
        RefundOrder refundOrder = new RefundOrder();
        refundOrder.setRefundNo(refundNo);
        refundOrder.setPayNo(payNo);
        refundOrder.setOrderNo(order.getOrderNo());
        refundOrder.setAmount(paymentOrder.getAmount());
        refundOrder.setStatus(0);
        refundOrder.setCreatedAt(now);
        refundOrder.setUpdatedAt(now);
        try {
            refundOrderMapper.insert(refundOrder);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.DUPLICATE_REQUEST, "该支付单已存在退款单");
        }

        if (!payChannel.refund(refundNo, payNo, paymentOrder.getAmount())) {
            throw new BizException(ErrorCode.PAY_FAILED, "渠道退款失败");
        }
        if (paymentOrderMapper.markRefunding(payNo, now) == 0) {
            throw new BizException(ErrorCode.CONFLICT, "支付单退款状态冲突");
        }
        if (!orderService.markRefunding(order.getOrderNo())) {
            throw new BizException(ErrorCode.CONFLICT, "订单退款状态冲突");
        }
        if (!seckillQuotaService.restoreQuota(userId, order.getActivityId(), order.getQuantity())) {
            throw new BizException(ErrorCode.CONFLICT, "额度回补失败");
        }
        paymentOrderMapper.markRefunded(payNo, now);
        orderService.markRefunded(order.getOrderNo());
        refundOrderMapper.markSuccess(refundNo, now);
        return refundResult(refundNo, payNo, 5);
    }

    private RefundResult refundResult(String refundNo, String payNo, int status) {
        RefundResult result = new RefundResult();
        result.setRefundNo(refundNo);
        result.setPayNo(payNo);
        result.setStatus(status);
        return result;
    }
}
