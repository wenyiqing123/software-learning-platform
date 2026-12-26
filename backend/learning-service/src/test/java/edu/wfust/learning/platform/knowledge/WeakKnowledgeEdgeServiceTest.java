package edu.wfust.learning.platform.knowledge;

import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.entity.QuizOptionDiagnosisEntity;
import edu.wfust.learning.platform.entity.QuizQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionAnalysisEntity;
import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.QuizOptionDiagnosisMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionAnalysisMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WeakKnowledgeEdgeServiceTest {

    private final ObjectMapper json = JsonMapper.builder().build();
    private final Clock fixedClock = Clock.fixed(Instant.parse("2026-12-26T10:00:00Z"), ZoneId.of("Asia/Shanghai"));

    @Test
    void aggregatesWrongQuestionAndLowRetentionEdgesWithSiblingVariantAndZeroAnswerLeak() {
        CourseMapper courses = mock(CourseMapper.class);
        KnowledgePointMapper points = mock(KnowledgePointMapper.class);
        KnowledgeMasteryMapper mastery = mock(KnowledgeMasteryMapper.class);
        WrongQuestionMapper wrongMapper = mock(WrongQuestionMapper.class);
        WrongQuestionAnalysisMapper analysisMapper = mock(WrongQuestionAnalysisMapper.class);
        QuizQuestionMapper questions = mock(QuizQuestionMapper.class);
        QuizOptionDiagnosisMapper diagnoses = mock(QuizOptionDiagnosisMapper.class);
        PythonGraphClient graphClient = mock(PythonGraphClient.class);

        CourseEntity c1 = new CourseEntity();
        c1.setId(2L); c1.setName("软件测试"); c1.setEnabled(true);
        when(courses.selectList(any())).thenReturn(List.of(c1));

        KnowledgePointEntity kpWrong = new KnowledgePointEntity();
        kpWrong.setId(11L); kpWrong.setCourseId(2L); kpWrong.setName("黑盒测试"); kpWrong.setGraphEntity("黑盒测试"); kpWrong.setEnabled(true);
        KnowledgePointEntity kpFading = new KnowledgePointEntity();
        kpFading.setId(12L); kpFading.setCourseId(2L); kpFading.setName("软件缺陷"); kpFading.setGraphEntity("软件缺陷"); kpFading.setEnabled(true);
        when(points.selectList(any())).thenReturn(List.of(kpWrong, kpFading));

        // kpFading 28 天前掌握 80%，按 14 天半衰期衰减后为 20% (< 60%)
        KnowledgeMasteryEntity fadingMastery = new KnowledgeMasteryEntity();
        fadingMastery.setUserId(27L); fadingMastery.setKnowledgePointId(12L);
        fadingMastery.setMasteryScore(new BigDecimal("80.00"));
        fadingMastery.setPeakMastery(new BigDecimal("80.00"));
        fadingMastery.setLastStudiedAt(LocalDateTime.of(2026, 11, 28, 12, 0));
        when(mastery.selectList(any())).thenReturn(List.of(fadingMastery));

        // kpWrong 存在一道未掌握错题 #101，且同知识点下有变式题 #102
        WrongQuestionEntity wrong = new WrongQuestionEntity();
        wrong.setId(501L); wrong.setUserId(27L); wrong.setQuestionId(101L); wrong.setWrongCount(2); wrong.setStatus("UNMASTERED");
        when(wrongMapper.selectList(any())).thenReturn(List.of(wrong));

        WrongQuestionAnalysisEntity analysis = new WrongQuestionAnalysisEntity();
        analysis.setUserId(27L); analysis.setQuestionId(101L);
        analysis.setErrorType("概念边界混淆");
        analysis.setRootCause("把内部控制流白盒覆盖误当成黑盒规约测试。");
        analysis.setRelatedTriplesJson("[{\"subject\":\"黑盒测试\",\"predicate\":\"特点\",\"object\":\"只检查外部接口和功能\"}]");
        when(analysisMapper.findLatestByUserQuestion(27L, 101L)).thenReturn(analysis);

        QuizQuestionEntity q101 = new QuizQuestionEntity();
        q101.setId(101L); q101.setCourseId(2L); q101.setKnowledgePointId(11L); q101.setQuestionType("SINGLE");
        q101.setStem("黑盒测试主要依据什么设计用例？");
        q101.setOptionsJson("[{\"key\":\"A\",\"text\":\"需求规格说明书\"},{\"key\":\"B\",\"text\":\"内部控制流\"}]");
        q101.setAnswerJson("[\"A\"]"); q101.setDifficulty(1); q101.setEnabled(true);

        QuizQuestionEntity q102Variant = new QuizQuestionEntity();
        q102Variant.setId(102L); q102Variant.setCourseId(2L); q102Variant.setKnowledgePointId(11L); q102Variant.setQuestionType("SINGLE");
        q102Variant.setStem("选课学分闭区间 [12,28] 的边界值测试输入应选哪组？");
        q102Variant.setOptionsJson("[{\"key\":\"A\",\"text\":\"11, 12, 28, 29\"},{\"key\":\"B\",\"text\":\"18, 19, 20, 21\"}]");
        q102Variant.setAnswerJson("[\"A\"]"); q102Variant.setDifficulty(3); q102Variant.setEnabled(true);

        QuizQuestionEntity q201 = new QuizQuestionEntity();
        q201.setId(201L); q201.setCourseId(2L); q201.setKnowledgePointId(12L); q201.setQuestionType("TRUE_FALSE");
        q201.setStem("修复缺陷后必须经过回归测试验证才能关闭。");
        q201.setOptionsJson("[{\"key\":\"TRUE\",\"text\":\"正确\"},{\"key\":\"FALSE\",\"text\":\"错误\"}]");
        q201.setAnswerJson("[\"TRUE\"]"); q201.setDifficulty(1); q201.setEnabled(true);

        when(questions.selectList(any())).thenReturn(List.of(q101, q102Variant, q201));
        when(diagnoses.selectList(any())).thenReturn(List.<QuizOptionDiagnosisEntity>of());

        when(graphClient.spaceId()).thenReturn(3);
        when(graphClient.retrieve("黑盒测试", 24)).thenReturn(new PythonGraphClient.PythonGraphResponse(
                "黑盒测试", List.of(),
                List.of(
                        new PythonGraphClient.Triple("黑盒测试", "特点", "只检查外部接口和功能", 0.92),
                        new PythonGraphClient.Triple("黑盒测试", "目的", "验证输入能否产生正确输出", 0.86)
                ),
                "", true, "space3"
        ));
        when(graphClient.retrieve("软件缺陷", 24)).thenReturn(new PythonGraphClient.PythonGraphResponse(
                "软件缺陷", List.of(),
                List.of(new PythonGraphClient.Triple("软件缺陷", "定义", "未达到需求规格说明书指明的功能", 0.89)),
                "", true, "space3"
        ));

        WeakKnowledgeEdgeService service = new WeakKnowledgeEdgeService(
                courses, points, mastery, wrongMapper, analysisMapper, questions, diagnoses, graphClient, null, json, fixedClock
        );

        WeakKnowledgeEdgeService.WeakEdgesResponse res = service.findWeakEdges(27L, 2L, "黑盒测试");
        assertThat(res.items()).isNotEmpty();

        WeakKnowledgeEdgeService.WeakEdgeItem first = res.items().getFirst();
        assertThat(first.sourceKind()).isEqualTo("WRONG_QUESTION");
        assertThat(first.remediationMode()).isEqualTo("WRONG_REMEDIATION");
        assertThat(first.subject()).isEqualTo("黑盒测试");
        assertThat(first.predicate()).isEqualTo("特点");
        assertThat(first.object()).isEqualTo("只检查外部接口和功能");
        assertThat(first.sourceQuestionId()).isEqualTo(101L);
        // 优先分配同知识点下的异题变式 #102 用于真实消错验证
        assertThat(first.verificationQuestion().id()).isEqualTo(102L);
        assertThat(first.clozeOptions()).hasSize(4).contains("特点");

        // 包含 14 天半衰期衰减至 20% 的 LOW_RETENTION 边
        assertThat(res.items()).anyMatch(item ->
                "LOW_RETENTION".equals(item.sourceKind())
                        && "MASTERY_BOOST".equals(item.remediationMode())
                        && "软件缺陷".equals(item.subject()));

        // 严禁在响应 JSON 中泄露任何标准答案字段
        var tree = json.valueToTree(res);
        String serialized = json.writeValueAsString(tree);
        assertThat(serialized).doesNotContain("answerJson").doesNotContain("correctAnswer");
        assertThat(tree.path("items").get(0).path("verificationQuestion").has("answer")).isFalse();
    }

    @Test
    void propagatesGraphUnavailableExceptionHonestlyWithoutFabricatingFakeEdges() {
        CourseMapper courses = mock(CourseMapper.class);
        KnowledgePointMapper points = mock(KnowledgePointMapper.class);
        KnowledgeMasteryMapper mastery = mock(KnowledgeMasteryMapper.class);
        WrongQuestionMapper wrongMapper = mock(WrongQuestionMapper.class);
        WrongQuestionAnalysisMapper analysisMapper = mock(WrongQuestionAnalysisMapper.class);
        QuizQuestionMapper questions = mock(QuizQuestionMapper.class);
        QuizOptionDiagnosisMapper diagnoses = mock(QuizOptionDiagnosisMapper.class);
        PythonGraphClient graphClient = mock(PythonGraphClient.class);

        CourseEntity c1 = new CourseEntity();
        c1.setId(2L); c1.setName("软件测试"); c1.setEnabled(true);
        when(courses.selectList(any())).thenReturn(List.of(c1));

        KnowledgePointEntity kp = new KnowledgePointEntity();
        kp.setId(11L); kp.setCourseId(2L); kp.setName("黑盒测试"); kp.setGraphEntity("黑盒测试"); kp.setEnabled(true);
        when(points.selectList(any())).thenReturn(List.of(kp));
        when(mastery.selectList(any())).thenReturn(List.of());
        when(wrongMapper.selectList(any())).thenReturn(List.of());

        QuizQuestionEntity q = new QuizQuestionEntity();
        q.setId(101L); q.setCourseId(2L); q.setKnowledgePointId(11L); q.setQuestionType("SINGLE");
        q.setStem("题干"); q.setOptionsJson("[{\"key\":\"A\",\"text\":\"选项\"}]"); q.setAnswerJson("[\"A\"]"); q.setEnabled(true);
        when(questions.selectList(any())).thenReturn(List.of(q));

        when(graphClient.retrieve("黑盒测试", 24)).thenThrow(new RestClientException("Python bridge offline"));

        WeakKnowledgeEdgeService service = new WeakKnowledgeEdgeService(
                courses, points, mastery, wrongMapper, analysisMapper, questions, diagnoses, graphClient, null, json, fixedClock
        );

        assertThatThrownBy(() -> service.findWeakEdges(27L, 2L, "黑盒测试"))
                .isInstanceOf(RestClientException.class);
    }
}
