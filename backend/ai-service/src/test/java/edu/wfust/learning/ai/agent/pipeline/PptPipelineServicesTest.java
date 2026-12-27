package edu.wfust.learning.ai.agent.pipeline;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.AgentObservabilityModels;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.pipeline.CourseSyllabusPlannerService.CourseConfigHint;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.CommitDraftRequest;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.ParsedPptxResponse;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PipelineCommitOutcome;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptJobStatus;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJob;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJobView;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.SlidePayload;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.TraceHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PptPipelineServicesTest {

    @Test
    @SuppressWarnings("unchecked")
    void jobStoreUsesOnlyRedisAclWhitelistCommandsEnforcesExpiryAndFallsBackOnFailure() {
        Map<String, String> backing = new ConcurrentHashMap<>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenAnswer(inv -> backing.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            backing.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv -> {
            String k = inv.getArgument(0, String.class);
            String v = inv.getArgument(1, String.class);
            return backing.putIfAbsent(k, v) == null;
        });
        when(redis.delete(anyString())).thenAnswer(inv -> backing.remove(inv.getArgument(0, String.class)) != null);

        AtomicReference<Instant> clockRef = new AtomicReference<>(Instant.parse("2026-12-15T10:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return clockRef.get(); }
        };

        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        PptPipelineJobStore store = new PptPipelineJobStore(redis, props, mutableClock);

        PptPipelineJob job = new PptPipelineJob(
                "ppt_acl_test_1",
                "1",
                PptJobStatus.PENDING_REVIEW,
                100,
                "PENDING_REVIEW",
                "[RANKED] 完成解析",
                "ch1.pptx",
                "软件工程",
                3,
                "tr-acl-1",
                "2026-12-15T10:00:00Z",
                "2026-12-15T10:00:00Z",
                "2026-12-16T10:00:00Z",
                null,
                null,
                null
        );
        store.save(job);

        assertThat(backing.keySet()).allSatisfy(k -> assertThat(k).startsWith("slp:as:ppt:"));
        PptPipelineJob loaded = store.findById("ppt_acl_test_1").orElseThrow();
        assertThat(loaded.stageMessage()).doesNotContain("RANKED");
        assertThat(store.listByAdmin("1")).hasSize(1);
        assertThat(store.listByAdmin("2")).isEmpty();

        // 分布式锁抢占、防重与释放
        assertThat(store.tryAcquireCommitLock("ppt_acl_test_1", "owner-a", Duration.ofSeconds(30))).isTrue();
        assertThat(store.tryAcquireCommitLock("ppt_acl_test_1", "owner-b", Duration.ofSeconds(30))).isFalse();
        store.releaseCommitLock("ppt_acl_test_1", "owner-b");
        assertThat(store.tryAcquireCommitLock("ppt_acl_test_1", "owner-b", Duration.ofSeconds(30))).isFalse();
        store.releaseCommitLock("ppt_acl_test_1", "owner-a");
        assertThat(store.tryAcquireCommitLock("ppt_acl_test_1", "owner-b", Duration.ofSeconds(30))).isTrue();

        // 逻辑超时（24h 后、物理清理窗口 24h10m 内）自动转 EXPIRED
        clockRef.set(Instant.parse("2026-12-16T10:05:00Z"));
        assertThat(store.findById("ppt_acl_test_1").orElseThrow().status()).isEqualTo(PptJobStatus.EXPIRED);

        // 严格禁止 ACL 黑名单命令
        verify(redis, never()).hasKey(anyString());
        verify(redis, never()).keys(anyString());
        verify(redis, never()).delete(anyCollection());
        verify(redis, never()).opsForList();
        verify(redis, never()).opsForSet();
        verify(redis, never()).opsForHash();
        verify(redis, never()).opsForZSet();

        // Redis 宕机时平滑回退到有界内存读写
        when(valueOps.get(anyString())).thenThrow(new RedisConnectionFailureException("redis down"));
        doAnswer(inv -> { throw new RedisConnectionFailureException("redis down"); })
                .when(valueOps).set(anyString(), anyString(), any(Duration.class));
        assertThat(store.findById("ppt_acl_test_1")).isPresent();
        PptPipelineJob memOnlyJob = new PptPipelineJob(
                "ppt_acl_mem_2", "1", PptJobStatus.QUEUED, 5, "QUEUED", "入队",
                "ch2.pptx", "软件工程", 3, "tr-acl-2",
                "2026-12-16T10:05:00Z", "2026-12-16T10:05:00Z", "2026-12-17T10:05:00Z",
                null, null, null
        );
        store.save(memOnlyJob);
        assertThat(store.findById("ppt_acl_mem_2")).isPresent();
    }

    @Test
    void iter2ExtractorRunsThreePassesFiltersSelfLoopsDeduplicatesAndAlignsSpace3() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getPptPipeline().setChunkSizeSlides(3);
        props.getPptPipeline().setChunkOverlapSlides(1);

        PptPipelineBridgeClient bridgeClient = mock(PptPipelineBridgeClient.class);
        when(bridgeClient.retrieveSpace3ForAlignment(anyString(), anyString())).thenReturn(
                new PythonKnowledgeResponse(
                        "需求分析",
                        List.of(new PythonEntity("需求分析", "需求分析", "space3", 0.9)),
                        List.of(new PythonTriple("需求分析", "包含", "需求获取", 0.92)),
                        "",
                        true,
                        ""
                )
        );

        AtomicInteger invCalls = new AtomicInteger();
        Iter2TripleExtractionService.AgentTextInvoker stubInvoker = (name, sys, user, timeout) -> {
            int n = invCalls.incrementAndGet();
            if (n <= 2) {
                // Pass 1 分两批返回初抽结果
                return """
                    <think>梳理本批核心概念</think>
                    ```json
                    {"triples":[
                      {"subject":"需求分析","predicate":"包含","object":"需求获取","confidence":0.9,"slideNumbers":[1],"evidenceQuote":"第1页"},
                      {"subject":"数据流图","predicate":"属于","object":"结构化分析","confidence":0.88,"slideNumbers":[2,999],"evidenceQuote":"第2页"}
                    ]}
                    ```
                    """;
            }
            if (n == 3) {
                // Pass 3 第 1 批：含自环、与 Space 3 重复项以及新项
                return """
                    {"triples":[
                      {"subject":"需求分析","predicate":"包含","object":"需求获取","confidence":0.91,"slideNumbers":[1,2],"evidenceQuote":"第1-2页"},
                      {"subject":"需求分析","predicate":"关联","object":"需求分析","confidence":0.5,"slideNumbers":[2]},
                      {"subject":"数据流图","predicate":"属于","object":"结构化分析","confidence":0.85,"slideNumbers":[2],"evidenceQuote":"第2页"}
                    ]}
                    """;
            }
            // Pass 3 第 2 批：与第 1 批重复的（合并 slideNumbers=[2,4] 置信度取 0.94）以及全新三元组
            return """
                {"triples":[
                  {"subject":"数据流图","predicate":"属于","object":"结构化分析","confidence":0.94,"slideNumbers":[4],"evidenceQuote":"第4页补充证据"},
                  {"subject":"用例图","predicate":"用于","object":"功能需求建模","confidence":0.89,"slideNumbers":[5],"evidenceQuote":"第5页"}
                ]}
                """;
        };

        Iter2TripleExtractionService extractor = new Iter2TripleExtractionService(
                props, bridgeClient, JsonMapper.builder().build(), stubInvoker);

        ParsedPptxResponse parsed = new ParsedPptxResponse(
                "ch2.pptx",
                5,
                5,
                false,
                List.of(
                        new SlidePayload(1, "需求阶段", "需求分析包含需求获取", "", 10),
                        new SlidePayload(2, "建模工具", "数据流图属于结构化分析", "", 12),
                        new SlidePayload(3, "过程", "需求验证检查一致性", "", 9),
                        new SlidePayload(4, "细化", "数据流图分层分解", "", 9),
                        new SlidePayload(5, "用例", "用例图用于功能需求建模", "", 11)
                )
        );

        var res = extractor.extract(parsed, "软件工程", "tr-ext-1");

        assertThat(invCalls.get()).isEqualTo(4); // 2 Pass1 chunks + 2 Pass3 chunks
        verify(bridgeClient, times(1)).retrieveSpace3ForAlignment(anyString(), eq("tr-ext-1"));
        assertThat(res.chunkCount()).isEqualTo(2);
        assertThat(res.rawTripleCount()).isEqualTo(5);
        assertThat(res.filteredSelfLoops()).isEqualTo(1);
        assertThat(res.deduplicatedCount()).isEqualTo(1);
        assertThat(res.existingGraphCount()).isEqualTo(1);
        assertThat(res.newTripleCount()).isEqualTo(2);
        assertThat(res.triples()).hasSize(3);

        var existingTriple = res.triples().get(0);
        assertThat(existingTriple.graphStatus()).isEqualTo("EXISTS_IN_GRAPH");
        assertThat(existingTriple.selected()).isFalse();

        var mergedTriple = res.triples().get(1);
        assertThat(mergedTriple.subject()).isEqualTo("数据流图");
        assertThat(mergedTriple.confidence()).isEqualTo(0.94);
        assertThat(mergedTriple.slideNumbers()).containsExactly(2, 4);
        assertThat(mergedTriple.graphStatus()).isEqualTo("NEW");
        assertThat(mergedTriple.selected()).isTrue();
    }

    @Test
    void syllabusPlannerNormalizesDuplicatesQuestionsAndGuardrails() {
        AgentScopeProperties props = new AgentScopeProperties();
        String noisyModelJson = """
            <think>规划章节与试题</think>
            ```json
            {
              "courseTitle": "[RANKED] 需求工程精讲",
              "description": "面向软件工程课程的需求建模",
              "chapters": [
                {
                  "chapterTitle": "第 1 章 需求基础",
                  "sortOrder": 1,
                  "knowledgePoints": [
                    {
                      "tempKey": "kp-a",
                      "title": "数据流图",
                      "graphEntity": "数据流图",
                      "summary": "描述数据流动与变换",
                      "prerequisitesTempKeys": ["kp-a", "missing-kp"]
                    },
                    {
                      "tempKey": "kp-b",
                      "title": "数据流图进阶",
                      "graphEntity": "数据流图",
                      "summary": "与上一知识点同实体时需自动去重后缀",
                      "prerequisitesTempKeys": ["kp-a"]
                    }
                  ]
                }
              ],
              "questionDrafts": [
                {
                  "knowledgePointTempKey": "kp-b",
                  "questionType": "TRUE_FALSE",
                  "stem": "数据流图可用来表示系统控制流。",
                  "options": [{"key":"A","text":"对"},{"key":"B","text":"错"}],
                  "answer": ["错误"],
                  "explanation": ""
                },
                {
                  "knowledgePointTempKey": "unknown-kp",
                  "questionType": "MULTIPLE",
                  "stem": "只有单一合法答案的多选题应降级为 SINGLE",
                  "options": [{"key":"A","text":"选项1"},{"key":"B","text":"选项2"}],
                  "answer": ["A", "Z"],
                  "explanation": "解析"
                }
              ]
            }
            ```
            """;

        CourseSyllabusPlannerService planner = new CourseSyllabusPlannerService(
                props, JsonMapper.builder().build(), (n, s, u, t) -> noisyModelJson);

        ParsedPptxResponse parsed = new ParsedPptxResponse(
                "req.pptx", 2, 2, false,
                List.of(new SlidePayload(1, "需求", "数据流图", "", 4))
        );
        var plan = planner.plan(parsed, "软件工程",
                new CourseConfigHint("CREATE_NEW", null, 3, "REQ-101", null, "2026 秋季", null, null),
                "tr-plan-1");

        assertThat(plan.courseDraft().mode()).isEqualTo("CREATE_NEW");
        assertThat(plan.courseDraft().targetSpaceId()).isEqualTo(3);
        assertThat(plan.courseDraft().courseCode()).isEqualTo("REQ-101");
        assertThat(plan.courseDraft().courseTitle()).doesNotContain("RANKED").isEqualTo("需求工程精讲");
        assertThat(plan.chapters()).hasSize(1);
        var kps = plan.chapters().getFirst().knowledgePoints();
        assertThat(kps).hasSize(2);
        assertThat(kps.get(0).graphEntity()).isNotEqualTo(kps.get(1).graphEntity());
        assertThat(kps.get(0).prerequisitesTempKeys()).isEmpty();
        assertThat(kps.get(1).prerequisitesTempKeys()).containsExactly("kp-a");

        assertThat(plan.questionDrafts()).hasSize(2);
        var tf = plan.questionDrafts().get(0);
        assertThat(tf.questionType()).isEqualTo("TRUE_FALSE");
        assertThat(tf.options()).extracting(PptPipelineModels.OptionDraft::key).containsExactly("TRUE", "FALSE");
        assertThat(tf.answer()).containsExactly("FALSE");
        assertThat(tf.explanation()).isNotBlank();

        var convertedSingle = plan.questionDrafts().get(1);
        assertThat(convertedSingle.questionType()).isEqualTo("SINGLE");
        assertThat(convertedSingle.knowledgePointTempKey()).isEqualTo("kp-a");
        assertThat(convertedSingle.answer()).containsExactly("A");
    }

    @Test
    void orchestratorHandlesAsyncFanoutCommitRollbackIdempotencyDegradedExportAndObs() throws Exception {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("memory");
        PptPipelineJobStore jobStore = new PptPipelineJobStore((StringRedisTemplate) null, props, Clock.systemUTC());
        AgentObservabilityStore obsStore = new AgentObservabilityStore();

        PptPipelineBridgeClient bridgeClient = mock(PptPipelineBridgeClient.class);
        when(bridgeClient.parsePptxSlides(eq("arch.pptx"), any(byte[].class), anyString())).thenReturn(
                new ParsedPptxResponse("arch.pptx", 2, 2, false, List.of(
                        new SlidePayload(1, "分层架构", "分层架构遵循依赖倒置原则", "", 15),
                        new SlidePayload(2, "依赖倒置", "高层模块不依赖低层模块", "", 15)
                ))
        );
        when(bridgeClient.retrieveSpace3ForAlignment(anyString(), anyString()))
                .thenReturn(new PythonKnowledgeResponse("", List.of(), List.of(), "", false, ""));

        Iter2TripleExtractionService extractor = new Iter2TripleExtractionService(
                props, bridgeClient, JsonMapper.builder().build(),
                (n, s, u, t) -> """
                    {"triples":[{"subject":"分层架构","predicate":"遵循","object":"依赖倒置原则","confidence":0.9,"slideNumbers":[1,2],"evidenceQuote":"第1-2页"}]}
                    """
        );
        CourseSyllabusPlannerService planner = new CourseSyllabusPlannerService(
                props, JsonMapper.builder().build(),
                (n, s, u, t) -> """
                    {"courseTitle":"软件体系结构","chapters":[{"chapterTitle":"第1章 架构风格","knowledgePoints":[{"tempKey":"kp-1","title":"分层架构","graphEntity":"分层架构"}]}],"questionDrafts":[]}
                    """
        );

        ExecutorService directOrFastPool = Executors.newFixedThreadPool(4);
        PptPipelineOrchestrator orchestrator = new PptPipelineOrchestrator(
                props,
                jobStore,
                bridgeClient,
                new AgentSequentialPipeline(),
                extractor,
                planner,
                obsStore,
                JsonMapper.builder().build(),
                Clock.systemUTC(),
                directOrFastPool,
                directOrFastPool,
                directOrFastPool
        );

        try {
            // 非 Space 3 / 非 .pptx 安全拒绝
            assertThatThrownBy(() -> orchestrator.startJob("1", new PptPipelineOrchestrator.StartJobRequest(
                    "arch.pptx", new byte[]{1, 2}, "软件工程", "CREATE_NEW", null, 2, null, null, null, null, null)))
                    .isInstanceOf(AiFailure.class)
                    .extracting(e -> ((AiFailure) e).status()).isEqualTo(HttpStatus.FORBIDDEN);

            assertThatThrownBy(() -> orchestrator.startJob("1", new PptPipelineOrchestrator.StartJobRequest(
                    "bad.pdf", new byte[]{1, 2}, "软件工程", "CREATE_NEW", null, 3, null, null, null, null, null)))
                    .isInstanceOf(AiFailure.class)
                    .extracting(e -> ((AiFailure) e).status()).isEqualTo(HttpStatus.BAD_REQUEST);

            var summary = orchestrator.startJob("1", new PptPipelineOrchestrator.StartJobRequest(
                    "arch.pptx", "PK\u0003\u0004mock".getBytes(StandardCharsets.UTF_8), "软件工程",
                    "CREATE_NEW", null, 3, "ARCH-201", "软件体系结构", "2026 秋季", null, null));

            // 等待异步阶段完成进入 PENDING_REVIEW
            PptPipelineJobView view = null;
            for (int i = 0; i < 60; i++) {
                view = orchestrator.getJob("1", summary.jobId());
                if (view.status() == PptJobStatus.PENDING_REVIEW) {
                    break;
                }
                Thread.sleep(25);
            }
            assertThat(view).isNotNull();
            assertThat(view.status()).isEqualTo(PptJobStatus.PENDING_REVIEW);
            assertThat(view.draft().triples()).hasSize(1);
            assertThat(view.draft().stats().newTripleCount()).isEqualTo(1);

            // 跨管理员 403 越权拦截
            String jobId = summary.jobId();
            assertThatThrownBy(() -> orchestrator.getJob("2", jobId))
                    .isInstanceOf(AiFailure.class)
                    .extracting(e -> ((AiFailure) e).status()).isEqualTo(HttpStatus.FORBIDDEN);

            // 首次提交遇到 400 校验失败，回退至 PENDING_REVIEW 保留草案
            when(bridgeClient.commitCourseToLearningService(any(), anyString(), anyString(), anyString()))
                    .thenThrow(new AiFailure(HttpStatus.BAD_REQUEST, "LEARNING_IMPORT_FAILED", "题目选项异常", true))
                    .thenReturn(new PipelineCommitOutcome(
                            77L, "ARCH-201", "软件体系结构", 3, 1, 1, 1, null, "NONE", 0,
                            "DEGRADED_EXPORT_PENDING", "图谱服务离线，已降级保留待补录三元组",
                            0, 0, 0, List.of(),
                            List.of(new PptPipelineModels.ExtractedTripleDraft(
                                    "tr-1", "=FORMULA(1)", "遵循", "依赖倒置原则", 0.9,
                                    "NEW", true, "arch.pptx", "第1章", List.of(1), "第1页", "软件工程"))
                    ));

            assertThatThrownBy(() -> orchestrator.commitJob("1", jobId, null, "Bearer admin-jwt"))
                    .isInstanceOf(AiFailure.class)
                    .extracting(e -> ((AiFailure) e).status()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(orchestrator.getJob("1", jobId).status()).isEqualTo(PptJobStatus.PENDING_REVIEW);

            // 修正后再次提交成功进入 DEGRADED_EXPORT_PENDING，再次提交走幂等返回不二次调用后端
            PipelineCommitOutcome outcome1 = orchestrator.commitJob("1", jobId, new CommitDraftRequest(null, null, null, null, null), "Bearer admin-jwt");
            PipelineCommitOutcome outcome2 = orchestrator.commitJob("1", jobId, null, "Bearer admin-jwt");
            assertThat(outcome1.courseId()).isEqualTo(77L);
            assertThat(outcome2.courseId()).isEqualTo(77L);
            verify(bridgeClient, times(2)).commitCourseToLearningService(any(), anyString(), anyString(), anyString());

            // 导出 CSV 防公式注入与 UTF-8 BOM 检查
            var csv = orchestrator.exportPendingTriples("1", jobId, "csv");
            String csvText = new String(csv.content(), StandardCharsets.UTF_8);
            assertThat(csvText).startsWith("\uFEFFsubject,predicate,object").contains("\"'=FORMULA(1)\"");

            // 观测台写入核验（严禁泄露原文，仅含结构化智能体标签）
            var overview = obsStore.getOverview(10);
            assertThat(overview.summary().totalRuns()).isGreaterThanOrEqualTo(2);
            assertThat(overview.subAgents()).extracting(AgentObservabilityModels.SubAgentStat::agentName)
                    .contains("Iter2TripleExtractor", "CourseSyllabusPlanner");
            assertThat(overview.recentTraces().getFirst().anonSessionTag()).startsWith("STU-");
        } finally {
            directOrFastPool.shutdownNow();
        }
    }

    @Test
    void orchestratorRejectsExpiredJobCommitWith410AndBridgeClientHandlesTokensAndDegradation() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("memory");
        AtomicReference<Instant> nowRef = new AtomicReference<>(Instant.parse("2026-12-15T10:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return nowRef.get(); }
        };
        PptPipelineJobStore jobStore = new PptPipelineJobStore((StringRedisTemplate) null, props, mutableClock);
        PptPipelineJob expiredCandidate = new PptPipelineJob(
                "ppt_exp_123456",
                "1",
                PptJobStatus.PENDING_REVIEW,
                100,
                "PENDING_REVIEW",
                "待审校",
                "exp.pptx",
                "软件工程",
                3,
                "tr-exp-1",
                "2026-12-15T10:00:00Z",
                "2026-12-15T10:00:00Z",
                "2026-12-15T12:00:00Z",
                null,
                null,
                null
        );
        jobStore.save(expiredCandidate);
        nowRef.set(Instant.parse("2026-12-15T13:00:00Z"));

        PptPipelineBridgeClient bridgeClient = mock(PptPipelineBridgeClient.class);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        PptPipelineOrchestrator orchestrator = new PptPipelineOrchestrator(
                props,
                jobStore,
                bridgeClient,
                new AgentSequentialPipeline(),
                new Iter2TripleExtractionService(props, bridgeClient, JsonMapper.builder().build(), (a, b, c, d) -> "{}"),
                new CourseSyllabusPlannerService(props, JsonMapper.builder().build(), (a, b, c, d) -> "{}"),
                null,
                JsonMapper.builder().build(),
                mutableClock,
                pool,
                pool,
                pool
        );
        try {
            assertThatThrownBy(() -> orchestrator.commitJob("1", "ppt_exp_123456", null, "Bearer admin-jwt"))
                    .isInstanceOf(AiFailure.class)
                    .extracting(e -> ((AiFailure) e).status()).isEqualTo(HttpStatus.GONE);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void bridgeClientForwardsInternalTokenIdempotencyTraceIdAndDegradesOn503Alignment() {
        RestClient.Builder bridgeBuilder = RestClient.builder().baseUrl("http://bridge.local");
        MockRestServiceServer bridgeServer = MockRestServiceServer.bindTo(bridgeBuilder).build();
        bridgeServer.expect(org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo("http://bridge.local/internal/files/parse-pptx-slides"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.method(HttpMethod.POST))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header(PptPipelineBridgeClient.INTERNAL_TOKEN_HEADER, "secret-token"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header(TraceHeaders.REQUEST_ID, "trace-br-1"))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess("""
                        {"filename":"ch1.pptx","totalSlides":1,"parsedSlides":1,"truncated":false,"slides":[{"slideNo":1,"title":"概述","bodyText":"内容","notesText":"","charCount":2}]}
                        """, MediaType.APPLICATION_JSON));

        RestClient.Builder learningBuilder = RestClient.builder().baseUrl("http://learning.local");
        MockRestServiceServer learningServer = MockRestServiceServer.bindTo(learningBuilder).build();
        learningServer.expect(org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo("http://learning.local/api/admin/ppt-pipeline/import-course"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.method(HttpMethod.POST))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header("Authorization", "Bearer admin-jwt"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header("X-Idempotency-Key", "ppt-commit-ppt_1"))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.header(TraceHeaders.REQUEST_ID, "trace-br-1"))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess("""
                        {"courseId":99,"courseCode":"SE-99","courseTitle":"软件工程","targetSpaceId":3,"chaptersCreated":1,"knowledgePointsCreated":1,"sectionsCreated":1,"questionVersionId":5,"questionVersionStatus":"DRAFT","questionsCreated":1,"graphSyncStatus":"SYNCED","graphSyncMessage":"OK","insertedVertices":1,"insertedEdges":1,"skippedDuplicates":0,"failedTriples":[],"pendingExportTriples":[]}
                        """, MediaType.APPLICATION_JSON));

        PythonKnowledgeClient knowledgeClient = mock(PythonKnowledgeClient.class);
        when(knowledgeClient.retrieve(anyString(), any(), any(), any()))
                .thenThrow(new KnowledgeServiceUnavailableException("offline", null));

        PptPipelineBridgeClient client = new PptPipelineBridgeClient(
                bridgeBuilder.build(),
                learningBuilder.build(),
                knowledgeClient,
                JsonMapper.builder().build(),
                "secret-token"
        );

        var parsed = client.parsePptxSlides("ch1.pptx", "PK\u0003\u0004ok".getBytes(StandardCharsets.UTF_8), "trace-br-1");
        assertThat(parsed.totalSlides()).isEqualTo(1);
        assertThat(client.retrieveSpace3ForAlignment("需求工程", "trace-br-1").triples()).isEmpty();
        var committed = client.commitCourseToLearningService(Map.of("mode", "CREATE_NEW"), "Bearer admin-jwt", "ppt-commit-ppt_1", "trace-br-1");
        assertThat(committed.courseId()).isEqualTo(99L);

        bridgeServer.verify();
        learningServer.verify();
    }

    @Test
    void iter2ExtractorRelocatesVerbatimBekoEvidenceFlagsRulesAndPreservesPass1Recovery() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getPptPipeline().setChunkSizeSlides(3);
        props.getPptPipeline().setChunkOverlapSlides(1);

        PptPipelineBridgeClient bridgeClient = mock(PptPipelineBridgeClient.class);
        when(bridgeClient.retrieveSpace3ForAlignment(anyString(), anyString())).thenReturn(
                new PythonKnowledgeResponse("等价类划分", List.of(), List.of(), "", false, "")
        );

        AtomicInteger invCalls = new AtomicInteger();
        Iter2TripleExtractionService.AgentTextInvoker stubInvoker = (name, sys, user, timeout) -> {
            int n = invCalls.incrementAndGet();
            if (n == 1) {
                // Pass 1：包含 1 条将在 Pass 3 被精炼漏掉的边缘候选（边界值分析）+ 主干三元组
                return """
                    {"triples":[
                      {"subject":"黑盒测试","predicate":"包含","object":"等价类划分","confidence":0.9,"slideNumbers":[1],"evidenceQuote":"模型自己概括的一句话"},
                      {"subject":"等价类划分","predicate":"常配合","object":"边界值分析","confidence":0.84,"slideNumbers":[1],"evidenceQuote":"第1页注释"}
                    ]}
                    """;
            }
            // Pass 3：仅保留主干 + 额外引入非对称逆边冲突（前置于）与长从句主语（>=18字）
            return """
                {"triples":[
                  {"subject":"黑盒测试","predicate":"包含","object":"等价类划分","confidence":0.93,"slideNumbers":[1],"evidenceQuote":"模型重写摘要"},
                  {"subject":"等价类划分","predicate":"前置于","object":"边界值分析","confidence":0.88,"slideNumbers":[2],"evidenceQuote":"等价类划分前置于边界值分析"},
                  {"subject":"边界值分析","predicate":"前置于","object":"等价类划分","confidence":0.87,"slideNumbers":[2],"evidenceQuote":"边界值分析前置于等价类划分"},
                  {"subject":"判断是否满足输入域是否合理以及是否符合规格说明以至于触发异常情况","predicate":"属于","object":"需求校验","confidence":0.80,"slideNumbers":[2],"evidenceQuote":"超长从句"}
                ]}
                """;
        };

        Iter2TripleExtractionService extractor = new Iter2TripleExtractionService(
                props, bridgeClient, JsonMapper.builder().build(), stubInvoker);

        ParsedPptxResponse parsed = new ParsedPptxResponse(
                "blackbox.pptx",
                2,
                2,
                false,
                List.of(
                        new SlidePayload(
                                1,
                                "黑盒测试方法",
                                "黑盒测试是面向功能规格的测试技术。黑盒测试包含等价类划分与判定表法。另外等价类划分常配合边界值分析设计用例。",
                                "",
                                56
                        ),
                        new SlidePayload(
                                2,
                                "测试方法顺序",
                                "等价类划分前置于边界值分析，反之边界值分析前置于等价类划分在部分教材中被并列讨论。",
                                "",
                                44
                        )
                )
        );

        var res = extractor.extract(parsed, "软件测试", "tr-beko-1");

        // 1. BEKO 原文逐字重定位：命中同时包含主宾语的最短连续原句
        var primary = res.triples().stream()
                .filter(t -> "黑盒测试".equals(t.subject()) && "等价类划分".equals(t.object()))
                .findFirst()
                .orElseThrow();
        assertThat(primary.candidateStage()).isEqualTo("ITER2_PRIMARY");
        assertThat(primary.evidenceStatus()).isEqualTo(OnlineBekoAndRulesSupport.EVIDENCE_VERBATIM_MATCHED);
        assertThat(primary.evidenceQuote()).isEqualTo("黑盒测试包含等价类划分与判定表法");
        assertThat(primary.selected()).isTrue();

        // 2. rules_only 守卫：非对称关系前置于逆边冲突 + 长从句主语标旗，且自动降级为默认不勾选（selected=false）
        var asym = res.triples().stream()
                .filter(t -> "前置于".equals(t.predicate()) && "等价类划分".equals(t.subject()))
                .findFirst()
                .orElseThrow();
        assertThat(asym.guardFlags()).contains(OnlineBekoAndRulesSupport.FLAG_ASYMMETRIC_CONFLICT);
        assertThat(asym.selected()).isFalse();

        var clausal = res.triples().stream()
                .filter(t -> "需求校验".equals(t.object()))
                .findFirst()
                .orElseThrow();
        assertThat(clausal.guardFlags()).contains(OnlineBekoAndRulesSupport.FLAG_CLAUSAL_SUBJECT);
        assertThat(clausal.selected()).isFalse();

        // 3. Pass 1 回收池：保留 Pass 3 移除的「等价类划分 常配合 边界值分析」，标记 PASS1_RECOVERY 且默认不勾选
        var recovered = res.triples().stream()
                .filter(t -> "PASS1_RECOVERY".equals(t.candidateStage()))
                .findFirst()
                .orElseThrow();
        assertThat(recovered.subject()).isEqualTo("等价类划分");
        assertThat(recovered.predicate()).isEqualTo("常配合");
        assertThat(recovered.object()).isEqualTo("边界值分析");
        assertThat(recovered.selected()).isFalse();
        assertThat(recovered.evidenceStatus()).isEqualTo(OnlineBekoAndRulesSupport.EVIDENCE_VERBATIM_MATCHED);
        assertThat(recovered.evidenceQuote()).isEqualTo("另外等价类划分常配合边界值分析设计用例");

        assertThat(res.verbatimMatchedCount()).isGreaterThanOrEqualTo(4);
        assertThat(res.guardFlaggedCount()).isEqualTo(3);
        assertThat(res.recoveryCandidateCount()).isEqualTo(1);
    }

    @Test
    void onlineRulesDetectOppositeRelationsAndIrreflexiveSelfLoops() {
        var flags = OnlineBekoAndRulesSupport.detectRuleFlags(List.of(
                new OnlineBekoAndRulesSupport.GuardCandidate("k1", "回归测试", "反映", "版本稳定性"),
                new OnlineBekoAndRulesSupport.GuardCandidate("k2", "回归测试", "不反映", "版本稳定性"),
                new OnlineBekoAndRulesSupport.GuardCandidate("k3", "单元模块", "包含", "单元模块")
        ));
        assertThat(flags.get("k1")).contains(OnlineBekoAndRulesSupport.FLAG_OPPOSITE_CONFLICT);
        assertThat(flags.get("k2")).contains(OnlineBekoAndRulesSupport.FLAG_OPPOSITE_CONFLICT);
        assertThat(flags.get("k3")).contains(OnlineBekoAndRulesSupport.FLAG_IRREFLEXIVE_SELF_LOOP);
    }
}
