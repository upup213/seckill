package com.seckilllab.common.web;

import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.result.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 从 X-User-Id 解析并校验当前用户。
 */
public class UserAuthInterceptor implements HandlerInterceptor {

    private static final String HEADER = "X-User-Id";

    private final UserValidator userValidator;

    public UserAuthInterceptor(UserValidator userValidator) {
        this.userValidator = userValidator;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String raw = request.getHeader(HEADER);
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        long userId;
        try {
            userId = Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        userValidator.validate(userId);
        UserContext.setUserId(userId);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        UserContext.clear();
    }
}
