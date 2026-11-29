package com.github.mxsm.rain.uid.security;

import com.github.mxsm.rain.uid.config.UidSecurityProperties;
import com.github.mxsm.rain.uid.core.common.ErrorCode;
import com.github.mxsm.rain.uid.core.common.Result;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Component
public class TokenAuthenticationFilter extends OncePerRequestFilter {

    private static final String API_KEY_HEADER = "X-API-Key";
    private static final Set<String> MONITOR_ASSETS = Set.of(
        "/monitor/index.html", "/monitor/monitor.css", "/monitor/monitor.js", "/monitor/chart.js", "/monitor/theme.js");

    static final String ADMIN_AUTHENTICATED = TokenAuthenticationFilter.class.getName() + ".adminAuthenticated";

    private final UidSecurityProperties properties;

    private final ObjectMapper objectMapper;

    public TokenAuthenticationFilter(UidSecurityProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = pathWithinApplication(request);
        return !properties.isEnabled()
            || (("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())) && MONITOR_ASSETS.contains(path))
            || path.equals("/actuator/health") || path.startsWith("/actuator/health/")
            || path.equals("/actuator/info");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        Set<String> allowedTokens = properties.generationTokenSet();
        Set<String> adminTokens = properties.adminTokenSet();
        String token = resolveToken(request);
        boolean admin = StringUtils.hasText(token) && adminTokens.contains(token);
        if (!admin && (!StringUtils.hasText(token) || !allowedTokens.contains(token))) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(response.getOutputStream(),
                Result.buildError(null, ErrorCode.UNAUTHORIZED, "Unauthorized"));
            return;
        }
        request.setAttribute(ADMIN_AUTHENTICATED, admin);
        filterChain.doFilter(request, response);
    }

    private String pathWithinApplication(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (StringUtils.hasText(contextPath) && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    private String resolveToken(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (StringUtils.hasText(authorization) && authorization.startsWith("Bearer ")) {
            return authorization.substring("Bearer ".length());
        }
        return request.getHeader(API_KEY_HEADER);
    }
}
