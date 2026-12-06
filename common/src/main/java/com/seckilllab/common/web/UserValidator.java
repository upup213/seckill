package com.seckilllab.common.web;

/**
 * 用户身份校验扩展点：实现方在用户不存在或禁用时应抛 BizException(FORBIDDEN)。
 */
public interface UserValidator {

    void validate(long userId);
}
