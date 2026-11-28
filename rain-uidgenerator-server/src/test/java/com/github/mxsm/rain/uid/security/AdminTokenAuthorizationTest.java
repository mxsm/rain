package com.github.mxsm.rain.uid.security;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.github.mxsm.rain.uid.config.UidSecurityProperties;
import com.github.mxsm.rain.uid.controller.SegmentUidGeneratorController;
import com.github.mxsm.rain.uid.core.SegmentUidGenerator;
import com.github.mxsm.rain.uid.handler.CommonExceptionHandler;
import com.github.mxsm.rain.uid.observability.UidMetrics;
import com.github.mxsm.rain.uid.service.AllocationService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.ObjectMapper;

@SpringJUnitWebConfig(AdminTokenAuthorizationTest.WebConfig.class)
class AdminTokenAuthorizationTest {

    @Autowired
    private WebApplicationContext context;
    @Autowired
    private AllocationService allocation;
    @Autowired
    private UidSecurityProperties security;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        security.setEnabled(true);
        reset(allocation);
        mvc = MockMvcBuilders.webAppContextSetup(context)
            .addFilters(new TokenAuthenticationFilter(security, new ObjectMapper())).build();
    }

    @Test
    void registrationRequiresAdministrator() throws Exception {
        mvc.perform(registration()).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(registration().header("X-API-Key", "generate")).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        verifyNoInteractions(allocation);

        mvc.perform(registration().header("Authorization", "Bearer admin")).andExpect(status().isOk());
        verify(allocation).registerBizCode("orders", 10);
    }

    @Test
    void bothRolesMayGenerateIds() throws Exception {
        for (String token : List.of("generate", "admin")) {
            mvc.perform(post("/api/v1/segment/uid/orders").header("X-API-Key", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"));
        }
    }

    @Test
    void disabledAuthenticationAllowsRegistration() throws Exception {
        security.setEnabled(false);
        mvc.perform(registration()).andExpect(status().isOk());
        verify(allocation).registerBizCode("orders", 10);
    }

    private MockHttpServletRequestBuilder registration() {
        return post("/api/v1/segment/rg").contentType(MediaType.APPLICATION_JSON)
            .content("{\"bizCode\":\"orders\",\"step\":10}");
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @Import({AdminTokenAuthorization.class, SegmentUidGeneratorController.class, CommonExceptionHandler.class})
    static class WebConfig {
        @Bean
        UidSecurityProperties securityProperties() {
            UidSecurityProperties result = new UidSecurityProperties();
            result.setTokens(List.of("generate"));
            result.setAdminTokens(List.of("admin"));
            return result;
        }

        @Bean
        AllocationService allocationService() {
            return mock(AllocationService.class);
        }

        @Bean
        SegmentUidGenerator segmentUidGenerator() {
            return mock(SegmentUidGenerator.class);
        }

        @Bean
        UidMetrics metrics() {
            return mock(UidMetrics.class);
        }
    }
}

