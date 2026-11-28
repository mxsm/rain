package com.github.mxsm.rain.uid.security;

import com.github.mxsm.rain.uid.config.UidSecurityProperties;
import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.exception.UidGenerateException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
public class AdminTokenAuthorization implements WebMvcConfigurer, HandlerInterceptor {

    private final UidSecurityProperties properties;

    public AdminTokenAuthorization(UidSecurityProperties properties) {
        this.properties = properties;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (properties.isEnabled() && handler instanceof HandlerMethod method
            && method.hasMethodAnnotation(AdminTokenRequired.class)
            && !Boolean.TRUE.equals(request.getAttribute(TokenAuthenticationFilter.ADMIN_AUTHENTICATED))) {
            throw new UidGenerateException(ErrorCode.UNAUTHORIZED, "Unauthorized");
        }
        return true;
    }
}
