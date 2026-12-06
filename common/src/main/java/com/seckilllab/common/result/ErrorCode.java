package com.seckilllab.common.result;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 统一业务错误码。
 */
@Getter
@AllArgsConstructor
public enum ErrorCode {

    OK(0, "ok", 200),
    PARAM_INVALID(40000, "参数错误", 400),
    UNAUTHORIZED(40100, "缺少或无效的用户身份", 401),
    FORBIDDEN(40300, "无权访问", 403),
    NOT_FOUND(40400, "资源不存在", 404),
    CONFLICT(40900, "状态冲突", 409),
    TOO_MANY_REQUESTS(42900, "请求过于频繁", 429),
    INTERNAL_ERROR(50000, "系统异常", 500),
    NOT_IMPLEMENTED(50100, "骨架占位：功能待实现", 200),
    SELL_OUT(20001, "商品已售罄", 200),
    LIMIT_EXCEEDED(20002, "超过限购数量", 200),
    ACTIVITY_UNAVAILABLE(20003, "活动未开始或已结束", 200),
    DUPLICATE_REQUEST(20004, "重复请求", 200),
    ACTIVITY_NOT_FOUND(20005, "活动不存在", 200),
    MQ_UNAVAILABLE(50301, "消息发送失败", 503),
    PAY_FAILED(30001, "支付失败", 200),
    SIGN_INVALID(30002, "验签失败", 200),
    AMOUNT_MISMATCH(30003, "金额不符", 200);

    private final int code;
    private final String message;
    private final int httpStatus;
}
