package com.github.mxsm.rain.uid.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.github.mxsm.rain.uid.config.UidSecurityProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

class TokenConfigurationTest {

    @Test
    void bindsTokenListsAndReusesImmutableMembershipSets() {
        var source = new MapConfigurationPropertySource(Map.of(
            "mxsm.uid.security.tokens", "read,write,read",
            "mxsm.uid.security.admin-tokens", "ops"));
        var properties = new Binder(source).bind("mxsm.uid.security", Bindable.of(UidSecurityProperties.class)).get();

        assertEquals(List.of("read", "write", "read"), properties.getTokens());
        assertEquals(Set.of("read", "write"), properties.generationTokenSet());
        assertEquals(Set.of("ops"), properties.adminTokenSet());
        assertSame(properties.generationTokenSet(), properties.generationTokenSet());
        assertSame(properties.adminTokenSet(), properties.adminTokenSet());
        assertThrows(UnsupportedOperationException.class, () -> properties.adminTokenSet().add("other"));
    }

    @Test
    void filterUsesNewCredentialsAfterBothRoleListsAreReplaced() throws Exception {
        var properties = new UidSecurityProperties();
        properties.setEnabled(true);
        properties.setTokens(List.of("before"));
        properties.setAdminTokens(List.of("admin-before"));
        var filter = new TokenAuthenticationFilter(properties, new ObjectMapper());

        assertEquals(200, statusFor(filter, "before"));
        assertEquals(200, statusFor(filter, "admin-before"));
        properties.setTokens(List.of("after"));
        properties.setAdminTokens(List.of("admin-after"));
        assertEquals(401, statusFor(filter, "before"));
        assertEquals(401, statusFor(filter, "admin-before"));
        assertEquals(200, statusFor(filter, "after"));
        assertEquals(200, statusFor(filter, "admin-after"));
    }

    private int statusFor(TokenAuthenticationFilter filter, String token) throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/v1/snowflake/uid");
        request.addHeader("X-API-Key", token);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    @Test
    void replacingConfigurationDropsRevokedTokensAndCopiesInputs() {
        var properties = new UidSecurityProperties();
        var tokens = new ArrayList<>(List.of("old"));
        properties.setTokens(tokens);
        properties.setAdminTokens(List.of("old-admin"));
        tokens.clear();
        assertEquals(List.of("old"), properties.getTokens());

        properties.setTokens(List.of("new"));
        properties.setAdminTokens(null);
        assertEquals(Set.of("new"), properties.generationTokenSet());
        assertFalse(properties.adminTokenSet().contains("old-admin"));
    }
}

