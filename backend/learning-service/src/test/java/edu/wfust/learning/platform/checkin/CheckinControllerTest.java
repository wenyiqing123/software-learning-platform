package edu.wfust.learning.platform.checkin;

import edu.wfust.learning.platform.checkin.CheckinModels.CheckinActionResponse;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinSummaryResponse;
import edu.wfust.learning.platform.config.ApiExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 校验 /api/checkin/** 权限边界、参数校验与无补签接口约束。
 */
@SpringJUnitConfig(CheckinControllerTest.Config.class)
@WebAppConfiguration
class CheckinControllerTest {

    @Configuration
    @EnableWebMvc
    @EnableMethodSecurity
    @EnableWebSecurity
    static class Config {
        @Bean
        SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .httpBasic(basic -> basic.disable())
                    .formLogin(form -> form.disable())
                    .exceptionHandling(errors -> errors
                            .authenticationEntryPoint((req, res, ex) -> res.sendError(401))
                            .accessDeniedHandler((req, res, ex) -> res.sendError(403)))
                    .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                    .build();
        }

        @Bean
        ApiExceptionHandler apiExceptionHandler() {
            return new ApiExceptionHandler();
        }

        @Bean
        CheckinService checkinService() {
            return mock(CheckinService.class);
        }

        @Bean
        CheckinController checkinController(CheckinService service) {
            return new CheckinController(service);
        }
    }

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private CheckinService checkinServiceProxy;

    private CheckinService checkinService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .apply(springSecurity())
                .build();
        checkinService = AopTestUtils.getUltimateTargetObject(checkinServiceProxy);
        reset(checkinService);
    }

    @Test
    void studentCanReadSummaryAndCheckInToday() throws Exception {
        CheckinSummaryResponse summary = new CheckinSummaryResponse(
                "2026-12-31", "2026-12", true, false, null, 5, 5, 1, 0, 1, 1, false,
                "贴士", List.of(), List.of(), List.of(), null);
        when(checkinService.getSummary(7L, null)).thenReturn(summary);
        when(checkinService.checkInToday(7L)).thenReturn(
                new CheckinActionResponse(false, 5, List.of(), summary));

        mockMvc.perform(get("/api/checkin/summary").with(user("7").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.today").value("2026-12-31"))
                .andExpect(jsonPath("$.totalPoints").value(5));

        mockMvc.perform(post("/api/checkin/today").with(user("7").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyCheckedIn").value(false))
                .andExpect(jsonPath("$.pointsAwarded").value(5));

        verify(checkinService).getSummary(7L, null);
        verify(checkinService).checkInToday(7L);
    }

    @Test
    void adminIsForbiddenAndUnauthenticatedIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/checkin/summary").with(user("3").roles("ADMIN")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/checkin/today").with(user("3").roles("ADMIN")))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/checkin/summary"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/checkin/today"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(checkinService);
    }

    @Test
    void invalidMonthReturnsBadRequestAndMakeupEndpointDoesNotExist() throws Exception {
        when(checkinService.getSummary(7L, "2026-13"))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "月份格式无效，请使用 YYYY-MM"));
        when(checkinService.getSummary(7L, "abc"))
                .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "月份格式无效，请使用 YYYY-MM"));

        mockMvc.perform(get("/api/checkin/summary").param("month", "2026-13").with(user("7").roles("STUDENT")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/checkin/summary").param("month", "abc").with(user("7").roles("STUDENT")))
                .andExpect(status().isBadRequest());

        RequestMappingHandlerMapping mappings = wac.getBean(RequestMappingHandlerMapping.class);
        Set<String> checkinPaths = mappings.getHandlerMethods().keySet().stream()
                .flatMap(info -> info.getPathPatternsCondition().getPatterns().stream()
                        .map(pattern -> info.getMethodsCondition().getMethods() + " " + pattern.getPatternString()))
                .filter(entry -> entry.contains("/api/checkin"))
                .collect(Collectors.toSet());
        assertThat(checkinPaths).containsExactlyInAnyOrder(
                "[GET] /api/checkin/summary",
                "[POST] /api/checkin/today"
        );

        MockMvc standalone = MockMvcBuilders.standaloneSetup(new CheckinController(checkinService)).build();
        standalone.perform(post("/api/checkin/makeup").with(user("7").roles("STUDENT")))
                .andExpect(status().isNotFound());
    }

    @Test
    void studentCanQueryHistoricalMonthAndReceiveIdempotentDuplicateCheckinResponse() throws Exception {
        CheckinSummaryResponse historySummary = new CheckinSummaryResponse(
                "2026-12-31", "2026-11", true, false, null, 5, 5, 1, 0, 1, 1, false,
                "历史月份贴士", List.of(), List.of(), List.of(), null);
        when(checkinService.getSummary(7L, "2026-11")).thenReturn(historySummary);
        when(checkinService.checkInToday(7L)).thenReturn(
                new CheckinActionResponse(true, 0, List.of(), historySummary));

        mockMvc.perform(get("/api/checkin/summary").param("month", "2026-11").with(user("7").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month").value("2026-11"))
                .andExpect(jsonPath("$.dailyTip").value("历史月份贴士"));

        mockMvc.perform(post("/api/checkin/today").with(user("7").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyCheckedIn").value(true))
                .andExpect(jsonPath("$.pointsAwarded").value(0));

        verify(checkinService).getSummary(7L, "2026-11");
        verify(checkinService).checkInToday(7L);
    }
}
