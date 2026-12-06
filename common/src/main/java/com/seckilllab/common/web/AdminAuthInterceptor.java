package com.seckilllab.common.web;

import com.seckilllab.common.config.SeckillProperties;
import com.seckilllab.common.exception.BizException;
import com.seckilllab.common.result.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Objects;

/**
 * 管理端 Token 校验。
 */
public class AdminAuthInterceptor implements HandlerInterceptor {

    private static final String HEADER = "X-Admin-Token";

    private final SeckillProperties properties;

    public AdminAuthInterceptor(SeckillProperties properties) {
        this.properties = properties;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!properties.getAdmin().isEnabled()) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        String token = request.getHeader(HEADER);
        if (!Objects.equals(token, properties.getAdmin().getToken())) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "缺少或无效的管理员令牌");
        }
        return true;
    }
}
