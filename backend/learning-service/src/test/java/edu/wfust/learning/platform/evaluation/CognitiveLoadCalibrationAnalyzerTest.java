package edu.wfust.learning.platform.evaluation;

import edu.wfust.learning.platform.config.ApiExceptionHandler;
import edu.wfust.learning.platform.mapper.EvaluationMapper;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(CognitiveLoadCalibrationAnalyzerTest.Config.class)
@WebAppConfiguration
class CognitiveLoadCalibrationAnalyzerTest {

    @Configuration
    @EnableWebMvc
    @EnableMethodSecurity
    @EnableWebSecurity
    static class Config {
        @Bean
        EvaluationMapper evaluationMapper() {
            return mock(EvaluationMapper.class);
        }

        @Bean
        EvaluationService evaluationService(EvaluationMapper mapper) {
            return new EvaluationService(mapper, JsonMapper.builder().build(), Clock.systemUTC());
        }

        @Bean
        EvaluationAdminController evaluationAdminController(EvaluationService service) {
            return new EvaluationAdminController(service);
        }

        @Bean
        ApiExceptionHandler apiExceptionHandler() {
            return new ApiExceptionHandler();
        }

        @Bean
        SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .exceptionHandling(errors -> errors.authenticationEntryPoint((req, res, ex) -> res.sendError(401)))
                    .authorizeHttpRequests(auth -> auth
                            .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                            .anyRequest().authenticated())
                    .build();
        }
    }

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private EvaluationMapper mapper;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac).apply(springSecurity()).build();
        reset(mapper);
    }

    @Test
    void classifiesAllFourQuadrantsAccuratelyAgainstMedianGainAndLoadThresholds() {
        // 4 条完整三维负荷会话（增益分别为 +25, +20, +10, +5 -> 中位数为 +15.0），外加 1 条未填三维量表的旧会话
        List<EvaluationMapper.DetailRow> rows = List.of(
                // Gain = +25 (>= 15), ECL = 2 (<= 3) -> OPTIMAL_GERMANE_SYNERGY
                new EvaluationMapper.DetailRow(101L, "RANKED", "T1", "A→B", 150, 4, 60.0, 85.0, null, true,
                        "[CL3D:ICL=4,ECL=2,GCL=6] 私密学生反馈文本A"),
                // Gain = +20 (>= 15), ECL = 5 (>= 4) -> PRODUCTIVE_INTRINSIC_CHALLENGE
                new EvaluationMapper.DetailRow(102L, "RANKED", "T1", "B→A", 260, 6, 55.0, 75.0, null, true,
                        "[CL3D:ICL=6,ECL=5,GCL=6] 私密学生反馈文本B"),
                // Gain = +10 (< 15), effort = 3 (<= 4), ECL = 2 (<= 3) -> ILLUSION_OF_COMPETENCE
                new EvaluationMapper.DetailRow(103L, "CONTROL", "T1", "A→B", 90, 3, 60.0, 70.0, null, true,
                        "[CL3D:ICL=2,ECL=2,GCL=3] 私密学生反馈文本C"),
                // Gain = +5 (< 15), effort = 7 (>= 5), ECL = 6 (>= 4) -> EXTRANEOUS_FRICTION_OVERLOAD
                new EvaluationMapper.DetailRow(104L, "CONTROL", "T1", "B→A", 420, 7, 60.0, 65.0, null, true,
                        "[CL3D:ICL=5,ECL=6,GCL=2] 私密学生反馈文本D"),
                // 旧会话（无三维 CL3D 前缀）：计入 totalCompletedSessions，不计入 calibratedThreeDimSessions
                new EvaluationMapper.DetailRow(105L, "CONTROL", "T1", "A→B", 200, 5, 60.0, 72.0, null, true,
                        "纯文本旧版反馈")
        );

        var report = CognitiveLoadCalibrationAnalyzer.analyze(rows);
        assertThat(report.totalCompletedSessions()).isEqualTo(5);
        assertThat(report.calibratedThreeDimSessions()).isEqualTo(4);
        assertThat(report.illusionOfCompetenceCount()).isEqualTo(1);
        assertThat(report.extraneousFrictionAlertCount()).isEqualTo(1);
        assertThat(report.quadrants()).hasSize(4);

        assertThat(report.quadrants())
                .extracting(CognitiveLoadCalibrationAnalyzer.CalibrationQuadrantItem::quadrantCode)
                .containsExactly(
                        "OPTIMAL_GERMANE_SYNERGY",
                        "PRODUCTIVE_INTRINSIC_CHALLENGE",
                        "ILLUSION_OF_COMPETENCE",
                        "EXTRANEOUS_FRICTION_OVERLOAD"
                );
        assertThat(report.quadrants())
                .extracting(CognitiveLoadCalibrationAnalyzer.CalibrationQuadrantItem::count)
                .containsExactly(1, 1, 1, 1);
        assertThat(report.quadrants())
                .extracting(CognitiveLoadCalibrationAnalyzer.CalibrationQuadrantItem::sharePercent)
                .containsExactly(25.0, 25.0, 25.0, 25.0);

        assertThat(report.byCondition()).hasSize(2);
        String serialized = JSON.writeValueAsString(report);
        assertThat(serialized).doesNotContain("私密学生反馈文本", "101", "102", "NaN", "Infinity");
    }

    @Test
    void computesTieCorrectedSpearmanRankCorrelationAccurately() {
        // 严格单调递增 -> +1.0
        Double pos = CognitiveLoadCalibrationAnalyzer.spearmanRankCorrelation(
                List.of(10.0, 20.0, 30.0, 40.0),
                List.of(2.0, 4.0, 5.0, 8.0)
        );
        assertThat(pos).isEqualTo(1.0);

        // 严格单调递减 -> -1.0
        Double neg = CognitiveLoadCalibrationAnalyzer.spearmanRankCorrelation(
                List.of(1.0, 2.0, 3.0, 4.0),
                List.of(25.0, 18.0, 10.0, 2.0)
        );
        assertThat(neg).isEqualTo(-1.0);

        // 带并列值平均秩校正：x = [2, 2, 4, 5] -> ranks [1.5, 1.5, 3.0, 4.0]；y = [20, 10, 5, 15] -> ranks [4.0, 2.0, 1.0, 3.0]
        // meanRx = 2.5, meanRy = 2.5; dx = [-1, -1, 0.5, 1.5], dy = [1.5, -0.5, -1.5, 0.5]
        // num = -1.5 + 0.5 - 0.75 + 0.75 = -1.0; sumDx2 = 1 + 1 + 0.25 + 2.25 = 4.5; sumDy2 = 2.25 + 0.25 + 2.25 + 0.25 = 5.0
        // rho = -1.0 / sqrt(22.5) = -0.2108185... -> round4 = -0.2108
        Double tied = CognitiveLoadCalibrationAnalyzer.spearmanRankCorrelation(
                List.of(2.0, 2.0, 4.0, 5.0),
                List.of(20.0, 10.0, 5.0, 15.0)
        );
        assertThat(tied).isCloseTo(-0.2108, within(0.0001));
    }

    @Test
    void returnsNullSpearmanWithoutNanOrInfinityForSmallSamplesOrZeroVariance() {
        assertThat(CognitiveLoadCalibrationAnalyzer.spearmanRankCorrelation(List.of(), List.of())).isNull();
        assertThat(CognitiveLoadCalibrationAnalyzer.spearmanRankCorrelation(List.of(1.0, 2.0), List.of(3.0, 4.0))).isNull();
        // N = 4 但 x 方差为 0
        assertThat(CognitiveLoadCalibrationAnalyzer.spearmanRankCorrelation(
                List.of(3.0, 3.0, 3.0, 3.0),
                List.of(5.0, 10.0, 15.0, 20.0)
        )).isNull();

        var emptyReport = CognitiveLoadCalibrationAnalyzer.analyze(List.of());
        assertThat(emptyReport.totalCompletedSessions()).isZero();
        assertThat(emptyReport.calibratedThreeDimSessions()).isZero();
        assertThat(emptyReport.spearmanEclVsGain()).isNull();
        assertThat(emptyReport.spearmanGclVsGain()).isNull();
        assertThat(emptyReport.spearmanElapsedVsEffort()).isNull();
        assertThat(emptyReport.quadrants()).hasSize(4);
    }

    @Test
    void supportsPostScoreFallbackWhenPreScoreMissing() {
        List<EvaluationMapper.DetailRow> postOnlyRows = List.of(
                new EvaluationMapper.DetailRow(1L, "RANKED", "T1", null, 120, 3, null, 90.0, null, true, "[CL3D:ICL=3,ECL=2,GCL=6]"),
                new EvaluationMapper.DetailRow(2L, "CONTROL", "T1", null, 300, 6, null, 60.0, null, true, "[CL3D:ICL=5,ECL=5,GCL=3]")
        );
        var report = CognitiveLoadCalibrationAnalyzer.analyze(postOnlyRows);
        assertThat(report.calibratedThreeDimSessions()).isEqualTo(2);
        assertThat(report.extraneousFrictionAlertCount()).isEqualTo(1);
    }

    @Test
    void enforcesAdminRoleAndAcademicBoundaryComplianceOnLoadCalibrationEndpoint() throws Exception {
        mockMvc.perform(get("/api/admin/evaluations/load-calibration"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/admin/evaluations/load-calibration")
                        .with(user("11").roles("STUDENT")))
                .andExpect(status().isForbidden());

        when(mapper.completedRows("RANKED")).thenReturn(List.of(
                new EvaluationMapper.DetailRow(1L, "RANKED", "T1", "A→B", 120, 3, 60.0, 88.0, null, true, "[CL3D:ICL=4,ECL=2,GCL=6]"),
                new EvaluationMapper.DetailRow(2L, "RANKED", "T1", "B→A", 160, 4, 62.0, 84.0, null, true, "[CL3D:ICL=4,ECL=3,GCL=5]"),
                new EvaluationMapper.DetailRow(3L, "RANKED", "T1", "A→B", 240, 6, 65.0, 72.0, null, true, "[CL3D:ICL=5,ECL=5,GCL=4]")
        ));

        var mvcRes = mockMvc.perform(get("/api/admin/evaluations/load-calibration")
                        .param("conditionKey", "RANKED")
                        .with(user("1").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCompletedSessions").value(3))
                .andExpect(jsonPath("$.calibratedThreeDimSessions").value(3))
                .andExpect(jsonPath("$.quadrants.length()").value(4))
                .andExpect(jsonPath("$.byCondition.length()").value(1))
                .andReturn();

        String body = mvcRes.getResponse().getContentAsString( java.nio.charset.StandardCharsets.UTF_8 );
        assertThat(body)
                .contains("不构成普遍因果结论")
                .contains("不依赖任何穿戴式设备")
                .doesNotContain("采集" + "生理信号")
                .doesNotContain("已证明" + "降低认知负荷")
                .doesNotContain("系统已" + "降低认知负荷")
                .doesNotContain("SM" + "-2");
    }
}
