package edu.wfust.learning.ai;

import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.WrongQuestionAnalyzeRequest;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** Regression guards for the thesis boundary: failed evidence is never presented as a valid answer. */
class ComplianceGuardTest {
    @Test
    void graphEvidenceFailureStopsBeforeAnyModelAnswer() {
        ChatModel model = mock(ChatModel.class);
        var service = new GroundedRankedAnswer(new AiModelClient(new ModelSettings(
                "https://provider.example/v1", "test-key", "fixed-model", .2, 128, Duration.ofSeconds(2)), model),
                JsonMapper.builder().build());

        var result = service.execute("问题", new PythonKnowledgeResponse(
                "问题", List.of(), List.of(), "原始提示", false, "template"), "原始提示");

        assertThat(result.failure()).isNotNull();
        assertThat(result.failure().code()).isEqualTo("KNOWLEDGE_INSUFFICIENT");
        assertThat(result.answer()).isBlank();
        verifyNoInteractions(model);
    }

    @Test
    void groundedTraceContainsVersionedHashesButNeverFixedPromptBody() throws Exception {
        ChatModel model = mock(ChatModel.class);
        var service = new GroundedRankedAnswer(new AiModelClient(new ModelSettings(
                "https://provider.example/v1", "test-key", "fixed-model", .2, 128, Duration.ofSeconds(2)), model),
                JsonMapper.builder().build());
        var result = service.execute("问题", new PythonKnowledgeResponse(
                "问题", List.of(), List.of(), "原始提示", false, "template"), "原始提示");
        String trace = JsonMapper.builder().build().writeValueAsString(result.trace());

        assertThat(trace).contains("selectionSystemPromptSha256");
        assertThat(trace).doesNotContain("[EVIDENCE_SELECTION_V1]");
        assertThat(trace).doesNotContain("[GROUNDED_ANSWER_V3]");
        assertThat(trace).doesNotContain("每条答案必须明确包含对应三元组");
    }

    @Test
    void learningGuidanceFallbackAndWrongQuestionHallucinatedTriplesRespectHonestBoundary() {
        PythonKnowledgeClient offlineKnowledge = mock(PythonKnowledgeClient.class);
        when(offlineKnowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenThrow(new KnowledgeServiceUnavailableException("offline", null));
        ChatModel nonJsonModel = mock(ChatModel.class);
        when(nonJsonModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("非JSON正文")))));

        var guidanceService = new LearningGuidanceService(
                offlineKnowledge,
                new AiModelClient(new ModelSettings("https://provider.example/v1", "test-key", "m", 0.2, 128, Duration.ofSeconds(2)), nonJsonModel),
                JsonMapper.builder().build()
        );
        var guidance = guidanceService.generate(new LearningGuidanceRequest(
                "薄弱型", "摘要",
                List.of(new LearningGuidanceRequest.StepInput("需求分析", "需求分析", 30.0, "先修", List.of(), "课程", 10)),
                List.of("需求分析 (30%)")
        ));
        assertThat(guidance.source()).isEqualTo("RULE_FALLBACK");

        AiModelClient hallucinatingClient = mock(AiModelClient.class);
        when(hallucinatingClient.call(anyString(), anyString(), anyInt()))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(
                        "{\"errorType\":\"概念混淆\",\"rootCause\":\"混淆概念\",\"conceptContrast\":\"对比\",\"relatedTriples\":[{\"subject\":\"虚构\",\"predicate\":\"无\",\"object\":\"节点\",\"interpretation\":\"假证据\"}],\"remediationSteps\":[\"复盘\"]}")))));
        var wqService = new WrongQuestionAnalyzeService(
                hallucinatingClient,
                mock(KnowledgeRetrievalEnhancer.class),
                new com.fasterxml.jackson.databind.ObjectMapper()
        );
        var wq = wqService.analyze(new WrongQuestionAnalyzeRequest(
                "题干", List.of(), List.of("B"), List.of("A"), "解析", List.of(), "需求分析", List.of()));
        assertThat(wq.relatedTriples()).isEmpty();
    }

    @Test
    void agentScopeTraceAndResponseNeverLeakFixedPromptsOrLegacySelectors() throws Exception {
        var step = new edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep(
                "step-1", "agent", "TutorCoordinator", "call_graph_evidence_coach", "completed", "success", "核查完成", 18L);
        var resp = new AnswerResponse(
                "什么是边界值分析",
                QaMode.RANKED,
                "边界值分析关注有效/无效等价类的边界附近输入。",
                List.of(),
                List.of(),
                false,
                42L,
                null,
                null,
                null,
                new AnswerResponse.Timings(10L, 32L, 42L),
                null,
                null,
                null,
                null,
                null,
                QaMode.RANKED.name(),
                false,
                "agentscope-v3",
                true,
                List.of(step)
        );
        String payload = JsonMapper.builder().build().writeValueAsString(resp);
        assertThat(resp.prompt()).isNull();
        assertThat(payload).contains("\"engine\":\"agentscope-v3\"", "\"socraticMode\":true");
        assertThat(payload).doesNotContain(
                "[EVIDENCE_SELECTION_V1]",
                "[GROUNDED_ANSWER_V3]",
                "每条答案必须明确包含对应三元组",
                "系统提示词"
        );
    }

    @Test
    void agentObservabilityOverviewNeverLeaksPromptTextsOrSensitiveStudentPayloads() throws Exception {
        var store = new edu.wfust.learning.ai.agent.AgentObservabilityStore();
        store.recordTutorRun(
                "trace-guard-[GROUNDED_ANSWER_V3]",
                "42",
                "session-42",
                "TUTOR_ASK",
                "agentscope-v3",
                true,
                88L,
                256L,
                "SUCCESS",
                List.of(),
                List.of()
        );
        String json = JsonMapper.builder().build().writeValueAsString(store.getOverview(10));
        assertThat(json).contains("STU-").doesNotContain(
                "[EVIDENCE_SELECTION_V1]",
                "[GROUNDED_ANSWER_V3]",
                "每条答案必须明确包含对应三元组",
                "系统提示词",
                "answer_json"
        );
    }

    @Test
    void pptPipelineDraftAndJobViewNeverLeakBackendPromptsOrAnswerJson() throws Exception {
        var props = new edu.wfust.learning.ai.agent.AgentScopeProperties();
        props.getSession().setStore("memory");
        var store = new edu.wfust.learning.ai.agent.pipeline.PptPipelineJobStore(
                (org.springframework.data.redis.core.StringRedisTemplate) null, props, java.time.Clock.systemUTC());
        var draft = new edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PipelineReviewDraft(
                new edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.CourseDraft(
                        "CREATE_NEW", null, 3, "SE-301", "软件工程", "2026 秋季",
                        "[GROUNDED_ANSWER_V3] 课程描述", "se.pptx", "v1"),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null
        );
        var job = new edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJob(
                "ppt_guard_1", "1",
                edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptJobStatus.PENDING_REVIEW,
                100, "PENDING_REVIEW", "[EVIDENCE_SELECTION_V1] 完成",
                "se.pptx", "软件工程", 3, "tr-guard-1",
                "2026-12-15T10:00:00Z", "2026-12-15T10:00:00Z", "2026-12-16T10:00:00Z",
                "[RANKED] 错误信息", draft, null
        );
        store.save(job);
        String json = JsonMapper.builder().build().writeValueAsString(store.findById("ppt_guard_1").orElseThrow().toView());
        assertThat(json).doesNotContain(
                "[EVIDENCE_SELECTION_V1]",
                "[GROUNDED_ANSWER_V3]",
                "每条答案必须明确包含对应三元组",
                "系统提示词",
                "answer_json"
        );
    }

    @Test
    void runtimeGovernancePreservesRedisAclNoPinningCompareIsolationAndV24Migrations() throws Exception {
        java.nio.file.Path aiMainRoot = java.nio.file.Files.exists(java.nio.file.Path.of("src/main/java"))
                ? java.nio.file.Path.of("src/main/java/edu/wfust/learning/ai")
                : java.nio.file.Path.of("backend/ai-service/src/main/java/edu/wfust/learning/ai");
        assertThat(java.nio.file.Files.isDirectory(aiMainRoot)).isTrue();

        List<String> forbiddenRedisTokens = List.of(
                ".multiGet(", ".opsForList(", ".opsForHash(", ".opsForSet(", ".opsForZSet(",
                ".increment(", ".decrement(", ".hasKey(", "RedisScript"
        );
        java.util.regex.Pattern forbiddenKeyCmdPattern = java.util.regex.Pattern.compile(
                "\\b(?:redis|redisTemplate|stringRedisTemplate)\\s*\\.\\s*(?:keys|scan)\\s*\\(");
        try (var stream = java.nio.file.Files.walk(aiMainRoot)) {
            List<java.nio.file.Path> javaFiles = stream
                    .filter(p -> p.toString().endsWith(".java"))
                    .toList();
            assertThat(javaFiles).isNotEmpty();
            for (java.nio.file.Path file : javaFiles) {
                String content = java.nio.file.Files.readString(file);
                for (String token : forbiddenRedisTokens) {
                    assertThat(content)
                            .as("Forbidden Redis ACL token %s in %s", token, file.getFileName())
                            .doesNotContain(token);
                }
                assertThat(forbiddenKeyCmdPattern.matcher(content).find())
                        .as("Forbidden Redis keys/scan command in %s", file.getFileName())
                        .isFalse();
            }
        }

        // 验证 /api/ai/compare* 与 AgentScope 运行时保持 100% 物理隔离
        for (String compareFile : List.of("AnswerComparisonCoordinator.java", "ComparisonExecutor.java")) {
            String src = java.nio.file.Files.readString(aiMainRoot.resolve(compareFile));
            assertThat(src).doesNotContain(
                    "TutorAgentOrchestrator",
                    "AgentRunCheckpointStore",
                    "ContextOffloadStore",
                    "AgentStateStore"
            );
        }

        // 验证异步/并发关键组件不含真实 synchronized 代码语法（忽略 Javadoc 注释）以避免 JDK 21 虚拟线程 Pinning
        java.util.regex.Pattern syncKeywordPattern = java.util.regex.Pattern.compile(
                "(?m)^\\s*(?:(?:public|private|protected|static|final)\\s+)*synchronized\\b|\\bsynchronized\\s*\\(");
        for (String lockFile : List.of(
                "agent/runtime/AgentBulkheadDispatcher.java",
                "agent/runtime/DistributedSessionLeaseManager.java",
                "agent/runtime/AclSafeRedisContextOffloadStore.java",
                "agent/runtime/MidRunSteeringCoordinator.java",
                "agent/runtime/BoundedInMemoryAgentRunCheckpointStore.java")) {
            String src = java.nio.file.Files.readString(aiMainRoot.resolve(lockFile));
            assertThat(syncKeywordPattern.matcher(src).find())
                    .as("No synchronized lock/method in %s", lockFile)
                    .isFalse();
        }

        // 验证严格 0 新增 Flyway 迁移（维持 24 个脚本 / V24）
        java.nio.file.Path migrationsDir = java.nio.file.Files.exists(
                java.nio.file.Path.of("../learning-service/src/main/resources/db/migration"))
                ? java.nio.file.Path.of("../learning-service/src/main/resources/db/migration")
                : java.nio.file.Path.of("backend/learning-service/src/main/resources/db/migration");
        try (var sqlFiles = java.nio.file.Files.list(migrationsDir)) {
            long count = sqlFiles.filter(p -> p.getFileName().toString().endsWith(".sql")).count();
            assertThat(count).isEqualTo(24L);
        }
    }
}
