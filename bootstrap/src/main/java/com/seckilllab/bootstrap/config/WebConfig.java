package com.seckilllab.bootstrap.config;

import com.seckilllab.common.config.SeckillProperties;
import com.seckilllab.common.web.AdminAuthInterceptor;
import com.seckilllab.common.web.UserAuthInterceptor;
import com.seckilllab.common.web.UserValidator;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 拦截器配置。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final UserValidator userValidator;
    private final SeckillProperties properties;

    public WebConfig(UserValidator userValidator, SeckillProperties properties) {
        this.userValidator = userValidator;
        this.properties = properties;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new UserAuthInterceptor(userValidator))
                .addPathPatterns("/api/seckill/**", "/api/orders/**", "/api/pay/**")
                // 支付回调由支付网关发起，无 X-User-Id
                .excludePathPatterns("/api/pay/callback");
        registry.addInterceptor(new AdminAuthInterceptor(properties))
                .addPathPatterns("/api/admin/**");
    }
}
