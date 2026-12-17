package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.common.TraceHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class LearningContextClientTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void propagatesStudentJwtAndTraceIdAndBlocksForbiddenAnswerKeys() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://learning-service:8081");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        LearningContextClient client = new LearningContextClient(builder.build(), json);
        StudentRequestContext ctx = new StudentRequestContext(
                "42", "Bearer stu-jwt-xyz", "trace-agent-ctx-1", false, Duration.ofSeconds(10), null);

        server.expect(requestTo("http://learning-service:8081/api/wrong-book"))
                .andExpect(header("Authorization", "Bearer stu-jwt-xyz"))
                .andExpect(header(TraceHeaders.REQUEST_ID, "trace-agent-ctx-1"))
                .andRespond(withSuccess("""
                        [
                          {
                            "wrongQuestionId": 101,
                            "knowledgePointName": "边界值分析",
                            "question": "边界值分析通常选取哪些输入点？",
                            "wrongCount": 2,
                            "answer_json": "SECRET_ANS",
                            "correctOptions": ["A", "B"],
                            "explanation": "SECRET_EXPLANATION"
                          }
                        ]
                        """, MediaType.APPLICATION_JSON));

        String wrongBookSummary = client.getWrongBookSummary(ctx, null, 8);
        assertThat(wrongBookSummary).contains("边界值分析", "questionStemSummary");
        assertThat(wrongBookSummary).doesNotContain("SECRET_ANS", "SECRET_EXPLANATION", "answer_json", "correctOptions");
        server.verify();
    }

    @Test
    void supportsPlanDateFieldAndPublishedMicroLessonGeneratedTextAndDegradesOn503() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://learning-service:8081");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        LearningContextClient client = new LearningContextClient(builder.build(), json);
        StudentRequestContext ctx = new StudentRequestContext(
                "42", "Bearer stu-jwt-xyz", "trace-agent-ctx-2", false, Duration.ofSeconds(10), null);

        server.expect(requestTo("http://learning-service:8081/api/study-plans/today"))
                .andRespond(withSuccess("""
                        {"date":"2026-12-15","budgetMinutes":30,"tasks":[{"id":1,"title":"复盘数据流图","state":"PENDING"}]}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://learning-service:8081/api/courses/1/study/sections/2/micro-lesson"))
                .andRespond(withSuccess("""
                        {"courseId":1,"sectionId":2,"title":"DFD 建模","status":"PUBLISHED","generatedText":"微课精讲：数据流图由加工、数据流、文件、源宿组成。"}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://learning-service:8081/api/knowledge/mastery-map"))
                .andRespond(withServiceUnavailable());

        String plan = client.getTodayStudyPlan(ctx);
        String microLesson = client.getPublishedMicroLesson(ctx, 1L, 2L);
        String mastery = client.getMasteryMap(ctx, null);

        assertThat(plan).contains("2026-12-15", "复盘数据流图");
        assertThat(microLesson).contains("微课精讲：数据流图由加工、数据流");
        assertThat(mastery).contains("暂不可达");
        server.verify();

        StudentRequestContext unauthCtx = new StudentRequestContext("42", "", "t", false, Duration.ofSeconds(5), null);
        assertThat(client.getTodayStudyPlan(unauthCtx)).contains("未携带学生认证上下文");
    }

    @Test
    void doesNotMisreport404MissingCourseAsServiceUnavailable() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://learning-service:8081");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        LearningContextClient client = new LearningContextClient(builder.build(), json);
        StudentRequestContext ctx = new StudentRequestContext(
                "42", "Bearer stu-jwt-xyz", "trace-agent-ctx-404", false, Duration.ofSeconds(10), null);

        server.expect(requestTo("http://learning-service:8081/api/knowledge/mastery-map?courseId=1"))
                .andRespond(withResourceNotFound()
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"REQUEST_REJECTED\",\"message\":\"课程不存在或已停用\"}"));

        String missingCourse = client.getMasteryMap(ctx, 1L);
        assertThat(missingCourse).contains("课程不存在或已停用", "省略 course_id");
        assertThat(missingCourse).doesNotContain("暂不可达");
        server.verify();
    }
}
