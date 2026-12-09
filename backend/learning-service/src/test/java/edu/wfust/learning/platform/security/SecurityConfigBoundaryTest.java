package edu.wfust.learning.platform.security;

import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import edu.wfust.learning.platform.config.SecurityConfig;
import edu.wfust.learning.platform.config.TraceIdFilter;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 验证 SecurityConfig 真实的 URL 级 /api/admin/** 隔离与 401/403 统一 JSON 错误体（含 traceId）。
 */
@SpringJUnitConfig(SecurityConfigBoundaryTest.TestConfig.class)
@WebAppConfiguration
class SecurityConfigBoundaryTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, TraceIdFilter.class})
    static class TestConfig {
        @Bean
        JwtAuthenticationFilter jwtAuthenticationFilter() {
            JwtService jwt = mock(JwtService.class);
            TokenRevocationService revocation = mock(TokenRevocationService.class);

            Claims studentClaims = Jwts.claims().subject("1").add("role", "STUDENT").build();
            Claims adminClaims = Jwts.claims().subject("2").add("role", "ADMIN").build();
            when(jwt.parse("student-token")).thenReturn(studentClaims);
            when(jwt.parse("admin-token")).thenReturn(adminClaims);

            return new JwtAuthenticationFilter(jwt, revocation);
        }

        @Bean
        StubAdminEndpoint stubAdminEndpoint() {
            return new StubAdminEndpoint();
        }
    }

    @RestController
    static class StubAdminEndpoint {
        @GetMapping("/api/admin/ping")
        String adminPing() {
            return "pong";
        }
    }

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private TraceIdFilter traceIdFilter;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
    }

    @Test
    void unauthenticatedRequestGetsStructuredJsonWithTraceId() throws Exception {
        mockMvc.perform(get("/api/admin/ping")
                        .header(TraceHeaders.REQUEST_ID, "trace-sec-401"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(TraceHeaders.REQUEST_ID, "trace-sec-401"))
                .andExpect(jsonPath("$.code").value(ErrorCodes.UNAUTHORIZED))
                .andExpect(jsonPath("$.traceId").value("trace-sec-401"));
    }

    @Test
    void studentAccessingAdminUrlGetsStructuredForbiddenJsonWithTraceIdAndAdminSucceeds() throws Exception {
        mockMvc.perform(get("/api/admin/ping")
                        .header("Authorization", "Bearer student-token")
                        .header(TraceHeaders.REQUEST_ID, "trace-sec-403"))
                .andExpect(status().isForbidden())
                .andExpect(header().string(TraceHeaders.REQUEST_ID, "trace-sec-403"))
                .andExpect(jsonPath("$.code").value(ErrorCodes.FORBIDDEN))
                .andExpect(jsonPath("$.traceId").value("trace-sec-403"));

        mockMvc.perform(get("/api/admin/ping")
                        .header("Authorization", "Bearer admin-token")
                        .header(TraceHeaders.REQUEST_ID, "trace-sec-200"))
                .andExpect(status().isOk())
                .andExpect(header().string(TraceHeaders.REQUEST_ID, "trace-sec-200"))
                .andExpect(content().string("pong"));
    }
}
