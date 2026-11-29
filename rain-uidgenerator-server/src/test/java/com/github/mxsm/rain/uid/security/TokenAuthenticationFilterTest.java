package com.github.mxsm.rain.uid.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.github.mxsm.rain.uid.config.UidSecurityProperties;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

class TokenAuthenticationFilterTest {

    @ParameterizedTest
    @CsvSource({
        "GET, /monitor/index.html, 200",
        "HEAD, /monitor/index.html, 200",
        "GET, /monitor/monitor.css, 200",
        "GET, /monitor/monitor.js, 200",
        "GET, /monitor/chart.js, 200",
        "GET, /monitor/theme.js, 200",
        "POST, /monitor/index.html, 401",
        "GET, /monitor/private.js, 401",
        "GET, /api/v1/monitor, 401"
    })
    void permitsAnonymousReadsOfOnlyPublicMonitorAssets(String method, String path, int expectedStatus)
        throws Exception {
        var properties = new UidSecurityProperties();
        properties.setEnabled(true);
        var filter = new TokenAuthenticationFilter(properties, new ObjectMapper());
        var request = new MockHttpServletRequest(method, "/rain" + path);
        request.setContextPath("/rain");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertEquals(expectedStatus, response.getStatus());
    }

    @Test
    void skipsAuthenticationWhenDisabled() throws Exception {
        UidSecurityProperties properties = new UidSecurityProperties();
        properties.setEnabled(false);
        TokenAuthenticationFilter filter = new TokenAuthenticationFilter(properties, new ObjectMapper());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/snowflake/uid");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(200, response.getStatus());
    }

    @Test
    void rejectsMissingTokenWhenEnabled() throws Exception {
        UidSecurityProperties properties = new UidSecurityProperties();
        properties.setEnabled(true);
        properties.setTokens(List.of("secret"));
        TokenAuthenticationFilter filter = new TokenAuthenticationFilter(properties, new ObjectMapper());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/snowflake/uid");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(401, response.getStatus());
    }

    @Test
    void acceptsBearerTokenWhenEnabled() throws Exception {
        UidSecurityProperties properties = new UidSecurityProperties();
        properties.setEnabled(true);
        properties.setTokens(List.of("secret"));
        TokenAuthenticationFilter filter = new TokenAuthenticationFilter(properties, new ObjectMapper());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/snowflake/uid");
        request.addHeader("Authorization", "Bearer secret");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(200, response.getStatus());
    }

    @Test
    void healthReadinessDoesNotRequireAuthentication() throws Exception {
        UidSecurityProperties properties = new UidSecurityProperties();
        properties.setEnabled(true);
        TokenAuthenticationFilter filter = new TokenAuthenticationFilter(properties, new ObjectMapper());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health/readiness");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(200, response.getStatus());
    }

    @Test
    void acceptsAdminTokenForGenerateEndpoint() throws Exception {
        UidSecurityProperties properties = new UidSecurityProperties();
        properties.setEnabled(true);
        properties.setAdminTokens(List.of("admin"));
        TokenAuthenticationFilter filter = new TokenAuthenticationFilter(properties, new ObjectMapper());
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/snowflake/uid");
        request.addHeader("Authorization", "Bearer admin");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(200, response.getStatus());
    }
}
