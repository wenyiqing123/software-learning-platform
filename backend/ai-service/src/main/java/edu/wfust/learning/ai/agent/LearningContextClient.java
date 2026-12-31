package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.runtime.ClassifiedToolException;
import edu.wfust.learning.ai.agent.runtime.ToolErrorCategory;
import edu.wfust.learning.ai.agent.scaffold.LearnerScaffoldSignal;
import edu.wfust.learning.common.TraceHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 面向 AgentScope 只读学情工具的下游客户端：
 * 透传当前学生 JWT 与 X-Request-Id 调用 learning-service，禁止直连业务数据库并严格屏蔽标准答案字段。
 */
@Component
public class LearningContextClient {
    private static final Logger log = LoggerFactory.getLogger(LearningContextClient.class);
    static final Set<String> FORBIDDEN_ANSWER_KEYS = Set.of(
            "answerjson", "answer_json", "correctoptions", "correct_options",
            "correctanswer", "correct_answer", "standardexplanation", "standard_explanation",
            "explanation", "answer"
    );

    private final RestClient client;
    private final RestClient signalClient;
    private final ObjectMapper json;

    @Autowired
    public LearningContextClient(
            @Value("${learning.service.base-url:http://127.0.0.1:8081}") String baseUrl,
            @Value("${learning.service.connect-timeout:3s}") Duration connectTimeout,
            @Value("${learning.service.read-timeout:20s}") Duration readTimeout,
            ObjectMapper json,
            ObjectProvider<AgentScopeProperties> propertiesProvider
    ) {
        this(
                buildDefaultRestClient(baseUrl, connectTimeout, readTimeout),
                buildSignalRestClient(baseUrl, resolveSignalTimeout(propertiesProvider)),
                json
        );
    }

    public LearningContextClient(
            String baseUrl,
            Duration connectTimeout,
            Duration readTimeout,
            ObjectMapper json
    ) {
        this(
                buildDefaultRestClient(baseUrl, connectTimeout, readTimeout),
                buildSignalRestClient(baseUrl, Duration.ofMillis(400)),
                json
        );
    }

    LearningContextClient(RestClient client, ObjectMapper json) {
        this(client, client, json);
    }

    LearningContextClient(RestClient client, RestClient signalClient, ObjectMapper json) {
        this.client = client;
        this.signalClient = signalClient == null ? client : signalClient;
        this.json = json;
    }

    public record HydratedHistoryEntry(String role, String content) {
    }

    /**
     * Elasticsearch / MySQL 兜底长文本召回片段（供助教并发预取与图谱子图证据 RRF 互补融合）。
     */
    public record FullTextRecallHit(String docType, String docTypeLabel, String title, String snippet, double score) {
    }

    /**
     * 在短超时预算下调用 learning-service 长文本全文检索接口（优先 Elasticsearch，离线自动降级 MySQL），
     * 仅召回课程小节讲义、证据微课、学生自有笔记与师生答疑，严格过滤标准答案相关字段。
     */
    public List<FullTextRecallHit> fetchFullTextRecall(StudentRequestContext ctx, String rawQuery, int maxHits) {
        if (ctx == null || rawQuery == null || rawQuery.isBlank()) {
            return List.of();
        }
        String auth = ctx.authorizationHeader();
        if (auth == null || auth.isBlank() || ctx.userId() == null
                || ctx.userId().isBlank() || "anonymous".equalsIgnoreCase(ctx.userId().trim())) {
            return List.of();
        }
        String cleanQuery = truncate(rawQuery.replaceAll("\\s+", " ").trim(), 80);
        if (cleanQuery.length() < 2) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(maxHits <= 0 ? 3 : maxHits, 5));
        String traceId = ctx.traceId();
        if (traceId == null || traceId.isBlank()) {
            traceId = MDC.get(TraceHeaders.MDC_KEY);
        }
        try {
            RestClient.RequestHeadersSpec<?> spec = signalClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/api/search/fulltext")
                            .queryParam("q", cleanQuery)
                            .queryParam("limit", limit)
                            .build())
                    .header("Authorization", auth);
            if (traceId != null && !traceId.isBlank()) {
                spec = spec.header(TraceHeaders.REQUEST_ID, traceId);
            }
            String deadlineHeader = edu.wfust.learning.common.DeadlineHeaders.sanitizeHeader(
                    org.slf4j.MDC.get(edu.wfust.learning.common.DeadlineHeaders.MDC_KEY));
            if (deadlineHeader != null) {
                spec = spec.header(edu.wfust.learning.common.DeadlineHeaders.HEADER, deadlineHeader);
            }
            String body = spec.retrieve().body(String.class);
            if (body == null || body.isBlank()) {
                return List.of();
            }
            JsonNode hits = json.readTree(body).path("hits");
            if (!hits.isArray() || hits.isEmpty()) {
                return List.of();
            }
            List<FullTextRecallHit> results = new ArrayList<>();
            for (JsonNode hit : hits) {
                if (hit == null || !hit.isObject()) continue;
                String docType = hit.path("docType").asText("").trim().toUpperCase(Locale.ROOT);
                // 仅保留教学讲义、微课、自有笔记与教师答疑，避免把历史助教对话回环喂回助教
                if (!Set.of("COURSE_SECTION", "MICRO_LESSON", "NOTE", "TEACHER_QA").contains(docType)) {
                    continue;
                }
                String docTypeLabel = hit.path("docTypeLabel").asText(docType).trim();
                String title = EvidenceAndAntiCheatMiddleware.scrubModelOutput(hit.path("title").asText("")).trim();
                String rawSnippet = hit.path("snippet").asText("").replaceAll("(?i)</?mark>", "");
                String snippet = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(
                        EvidenceAndAntiCheatMiddleware.scrubModelOutput(rawSnippet).trim());
                if (title.isEmpty() && snippet.isEmpty()) continue;
                double score = hit.path("score").asDouble(0.0);
                results.add(new FullTextRecallHit(docType, docTypeLabel, truncate(title, 60), truncate(snippet, 180), score));
                if (results.size() >= limit) break;
            }
            return List.copyOf(results);
        } catch (Exception ex) {
            log.debug("长文本全文证据并发预取降级（不影响主问答）: {}", ex.getMessage());
            return List.of();
        }
    }

    /**
     * 在 Redis 会话状态过期或重启丢失后，从 learning-service 拉取当前学生自有会话的近期脱敏消息用于冷启动水合。
     * 仅接受纯正整数 sessionId 以防路径注入，并采用短超时 signalClient 保障主问答首字延迟。
     */
    public List<HydratedHistoryEntry> fetchSessionHistoryForHydration(
            StudentRequestContext ctx,
            String rawSessionId,
            int maxEntries
    ) {
        if (ctx == null || rawSessionId == null || rawSessionId.isBlank()) {
            return List.of();
        }
        String cleanSessionId = rawSessionId.trim();
        if (!cleanSessionId.matches("^[1-9]\\d{0,18}$")) {
            return List.of();
        }
        String auth = ctx.authorizationHeader();
        if (auth == null || auth.isBlank() || ctx.userId() == null
                || ctx.userId().isBlank() || "anonymous".equalsIgnoreCase(ctx.userId().trim())) {
            return List.of();
        }
        String traceId = ctx.traceId();
        if (traceId == null || traceId.isBlank()) {
            traceId = MDC.get(TraceHeaders.MDC_KEY);
        }
        int limit = Math.max(2, Math.min(maxEntries <= 0 ? 20 : maxEntries, 40));
        try {
            RestClient.RequestHeadersSpec<?> spec = signalClient.get()
                    .uri("/api/tutor/sessions/{sessionId}/messages", cleanSessionId)
                    .header("Authorization", auth);
            if (traceId != null && !traceId.isBlank()) {
                spec = spec.header(TraceHeaders.REQUEST_ID, traceId);
            }
            String deadlineHeader = edu.wfust.learning.common.DeadlineHeaders.sanitizeHeader(
                    org.slf4j.MDC.get(edu.wfust.learning.common.DeadlineHeaders.MDC_KEY));
            if (deadlineHeader != null) {
                spec = spec.header(edu.wfust.learning.common.DeadlineHeaders.HEADER, deadlineHeader);
            }
            String body = spec.retrieve().body(String.class);
            if (body == null || body.isBlank()) {
                return List.of();
            }
            JsonNode root = json.readTree(body);
            if (root == null || !root.isArray() || root.isEmpty()) {
                return List.of();
            }
            List<HydratedHistoryEntry> entries = new ArrayList<>();
            for (JsonNode item : root) {
                if (item == null || !item.isObject()) {
                    continue;
                }
                String role = item.path("role").asText("").trim().toUpperCase(Locale.ROOT);
                if (!"USER".equals(role) && !"ASSISTANT".equals(role)) {
                    continue;
                }
                String rawContent = item.path("content").asText("");
                String cleaned = EvidenceAndAntiCheatMiddleware.scrubModelOutput(rawContent).trim();
                if (cleaned.isEmpty()) {
                    continue;
                }
                entries.add(new HydratedHistoryEntry(role, truncate(cleaned, 400)));
            }
            if (entries.size() > limit) {
                return List.copyOf(entries.subList(entries.size() - limit, entries.size()));
            }
            return List.copyOf(entries);
        } catch (Exception ex) {
            log.debug("会话历史水合拉取降级（不影响主问答）: {}", ex.getMessage());
            return List.of();
        }
    }

    private static Duration resolveSignalTimeout(ObjectProvider<AgentScopeProperties> propertiesProvider) {
        AgentScopeProperties props = propertiesProvider == null ? null : propertiesProvider.getIfAvailable();
        if (props != null && props.getScaffolding() != null && props.getScaffolding().getSignalTimeout() != null) {
            return props.getScaffolding().getSignalTimeout();
        }
        return Duration.ofMillis(400);
    }

    private static RestClient buildSignalRestClient(String baseUrl, Duration signalTimeout) {
        Duration effective = (signalTimeout == null || signalTimeout.toMillis() < 100L)
                ? Duration.ofMillis(400)
                : signalTimeout;
        Duration connect = effective.compareTo(Duration.ofMillis(400)) > 0 ? Duration.ofMillis(400) : effective;
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connect)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(effective);
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    private static RestClient buildDefaultRestClient(String baseUrl, Duration connectTimeout, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout == null ? Duration.ofSeconds(3) : connectTimeout)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout == null ? Duration.ofSeconds(8) : readTimeout);
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    public String getMasteryMap(StudentRequestContext ctx, Long courseId) {
        String uri = courseId != null && courseId > 0
                ? "/api/knowledge/mastery-map?courseId=" + courseId
                : "/api/knowledge/mastery-map";
        return fetchAndProject(ctx, uri, root -> {
            Map<String, Object> out = new LinkedHashMap<>();
            List<Map<String, Object>> points = new ArrayList<>();
            JsonNode nodes = root.path("points");
            if (!nodes.isArray()) {
                nodes = root.path("items");
            }
            if (!nodes.isArray() && root.isArray()) {
                nodes = root;
            }
            int limit = 0;
            for (JsonNode item : nodes) {
                if (limit++ >= 12) {
                    break;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                copyIfPresent(item, row, "id", "knowledgePointId", "name", "courseName",
                        "masteryScore", "effectiveMastery", "peakMastery", "retentionState",
                        "daysSinceLastStudy", "wrongCount");
                points.add(row);
            }
            copyIfPresent(root, out, "courseName", "averageMastery", "averageEffectiveMastery", "weakCount");
            out.put("points", points);
            return out;
        }, "个人掌握图谱摘要");
    }

    public String getCognitiveLearningPathway(StudentRequestContext ctx, Long courseId) {
        String uri = courseId != null && courseId > 0
                ? "/api/diagnosis/learning-pathway?refreshGuidance=false&courseId=" + courseId
                : "/api/diagnosis/learning-pathway?refreshGuidance=false";
        return fetchAndProject(ctx, uri, root -> {
            Map<String, Object> out = new LinkedHashMap<>();
            copyIfPresent(root, out, "profileType", "profileLabel", "summary", "cycleStatus", "weakCount");
            List<Map<String, Object>> steps = new ArrayList<>();
            int limit = 0;
            for (JsonNode step : root.path("steps")) {
                if (limit++ >= 8) {
                    break;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                copyIfPresent(step, row, "knowledgePointId", "knowledgePointName", "graphEntity",
                        "effectiveMastery", "reason", "courseName", "priority");
                steps.add(row);
            }
            out.put("steps", steps);
            return out;
        }, "认知诊断与先修路径");
    }

    public String getWrongBookSummary(StudentRequestContext ctx, Long courseId, Integer limit) {
        int maxRows = limit == null || limit < 1 ? 8 : Math.min(limit, 15);
        return fetchAndProject(ctx, "/api/wrong-book", root -> {
            JsonNode arr = root.isArray() ? root : root.path("items");
            List<Map<String, Object>> rows = new ArrayList<>();
            for (JsonNode item : arr) {
                if (courseId != null && courseId > 0 && item.hasNonNull("courseId")
                        && item.path("courseId").asLong(-1L) != courseId) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                copyIfPresent(item, row, "id", "wrongQuestionId", "questionId", "courseId",
                        "courseName", "knowledgePointId", "knowledgePointName", "wrongCount", "status");
                String stem = textOrNull(item, "question");
                if (stem == null) {
                    stem = textOrNull(item, "questionStem");
                }
                if (stem != null) {
                    row.put("questionStemSummary", truncate(stem, 140));
                }
                rows.add(row);
                if (rows.size() >= maxRows) {
                    break;
                }
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("wrongQuestions", rows);
            return out;
        }, "个人错题本摘要");
    }

    public String getDueSpacedReviews(StudentRequestContext ctx) {
        return fetchAndProject(ctx, "/api/spaced-reviews/due", root -> {
            JsonNode arr = root.isArray() ? root : root.path("items");
            List<Map<String, Object>> cards = new ArrayList<>();
            int limit = 0;
            for (JsonNode item : arr) {
                if (limit++ >= 10) {
                    break;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                copyIfPresent(item, row, "wrongQuestionId", "questionId", "knowledgePoint",
                        "questionType", "wrongCount", "dueAt", "previousIntervalMinutes");
                String stem = textOrNull(item, "question");
                if (stem != null) {
                    row.put("questionStemSummary", truncate(stem, 120));
                }
                cards.add(row);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("dueReviews", cards);
            return out;
        }, "到期错题间隔复习队列");
    }

    public String getTodayStudyPlan(StudentRequestContext ctx) {
        return fetchAndProject(ctx, "/api/study-plans/today", root -> {
            Map<String, Object> out = new LinkedHashMap<>();
            copyIfPresent(root, out, "date", "planDate", "budgetMinutes", "completedMinutes", "pendingMinutes");
            List<Map<String, Object>> tasks = new ArrayList<>();
            int limit = 0;
            for (JsonNode task : root.path("tasks")) {
                if (limit++ >= 10) {
                    break;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                copyIfPresent(task, row, "id", "type", "targetId", "title", "detail", "minutes", "reason", "state");
                tasks.add(row);
            }
            out.put("tasks", tasks);
            return out;
        }, "今日学习计划");
    }

    public String getLearningRecommendations(StudentRequestContext ctx) {
        return fetchAndProject(ctx, "/api/recommendations", root -> {
            JsonNode arr = root.isArray() ? root : root.path("items");
            List<Map<String, Object>> items = new ArrayList<>();
            int limit = 0;
            for (JsonNode item : arr) {
                if (limit++ >= 8) {
                    break;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                copyIfPresent(item, row, "knowledgePointId", "knowledgePointName", "graphEntity",
                        "courseId", "courseName", "sectionId", "masteryScore", "effectiveMastery", "reason");
                items.add(row);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("recommendations", items);
            return out;
        }, "个性化规则推荐");
    }

    public String getPrerequisitePath(StudentRequestContext ctx, Long knowledgePointId) {
        if (knowledgePointId == null || knowledgePointId <= 0) {
            return "未提供有效的知识点 ID，无法查询先修路径。";
        }
        return fetchAndProject(ctx, "/api/knowledge/learning-path?targetId=" + knowledgePointId, root -> {
            Map<String, Object> out = new LinkedHashMap<>();
            copyIfPresent(root, out, "targetId", "targetName", "blockedCount", "summary");
            List<Map<String, Object>> nodes = new ArrayList<>();
            JsonNode steps = root.path("steps").isArray() ? root.path("steps") : root.path("nodes");
            int limit = 0;
            for (JsonNode node : steps) {
                if (limit++ >= 10) {
                    break;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                copyIfPresent(node, row, "knowledgePointId", "name", "graphEntity", "masteryScore", "status", "blocked");
                nodes.add(row);
            }
            out.put("steps", nodes);
            return out;
        }, "先修知识路径");
    }

    /**
     * 以短超时（默认 400ms）非阻塞拉取学生脱敏学情支架信号；
     * 匿名、超时、网络故障或解析异常一律静默返回 null，绝不阻断主问答流程。
     */
    public LearnerScaffoldSignal fetchLearnerScaffoldSignal(StudentRequestContext ctx, String focusEntity) {
        String auth = ctx == null ? null : ctx.authorizationHeader();
        if (auth == null || auth.isBlank() || ctx.userId() == null
                || ctx.userId().isBlank() || "anonymous".equalsIgnoreCase(ctx.userId().trim())) {
            return null;
        }
        String traceId = ctx.traceId();
        if (traceId == null || traceId.isBlank()) {
            traceId = MDC.get(TraceHeaders.MDC_KEY);
        }
        final String finalTraceId = traceId;
        final String cleanFocus = (focusEntity == null || focusEntity.isBlank()) ? null : truncate(focusEntity.trim(), 120);
        try {
            RestClient.RequestHeadersSpec<?> spec = signalClient.get()
                    .uri(uriBuilder -> {
                        uriBuilder.path("/api/diagnosis/learner-scaffold-signal");
                        if (cleanFocus != null) {
                            uriBuilder.queryParam("focusEntity", cleanFocus);
                        }
                        return uriBuilder.build();
                    })
                    .header("Authorization", auth);
            if (finalTraceId != null && !finalTraceId.isBlank()) {
                spec = spec.header(TraceHeaders.REQUEST_ID, finalTraceId);
            }
            String deadlineHeader = edu.wfust.learning.common.DeadlineHeaders.sanitizeHeader(
                    org.slf4j.MDC.get(edu.wfust.learning.common.DeadlineHeaders.MDC_KEY));
            if (deadlineHeader != null) {
                spec = spec.header(edu.wfust.learning.common.DeadlineHeaders.HEADER, deadlineHeader);
            }
            String body = spec.retrieve().body(String.class);
            if (body == null || body.isBlank()) {
                return null;
            }
            JsonNode tree = json.readTree(body);
            List<String> tags = new ArrayList<>();
            JsonNode tagsNode = tree.path("recentMisconceptionTags");
            if (tagsNode.isArray()) {
                for (JsonNode t : tagsNode) {
                    if (t != null && t.isString() && !t.asText().isBlank() && tags.size() < 2) {
                        tags.add(t.asText().trim());
                    }
                }
            }
            Double mastery = tree.hasNonNull("focusConceptMastery") && tree.path("focusConceptMastery").isNumber()
                    ? tree.path("focusConceptMastery").asDouble()
                    : null;
            return new LearnerScaffoldSignal(
                    textOrNull(tree, "profileType"),
                    textOrNull(tree, "profileLabel"),
                    textOrNull(tree, "autonomyLevel"),
                    textOrNull(tree, "focusConceptName"),
                    mastery,
                    tree.path("prerequisiteBlocked").asBoolean(false),
                    tags,
                    tree.path("recentHighLoadAlert").asBoolean(false),
                    textOrNull(tree, "recommendedHintIntensity"),
                    textOrNull(tree, "signalBasis")
            );
        } catch (Exception ex) {
            log.debug("学情支架信号读取超时或降级（不影响主问答）: {}", ex.getMessage());
            return null;
        }
    }

    public String getPublishedMicroLesson(StudentRequestContext ctx, Long courseId, Long sectionId) {
        if (courseId == null || courseId <= 0 || sectionId == null || sectionId <= 0) {
            return "未提供有效的课程 ID 与小节 ID，无法读取已发布微课。";
        }
        String uri = "/api/courses/" + courseId + "/study/sections/" + sectionId + "/micro-lesson";
        return fetchAndProject(ctx, uri, root -> {
            Map<String, Object> out = new LinkedHashMap<>();
            copyIfPresent(root, out, "courseId", "sectionId", "title", "status", "knowledgePointName", "summary");
            String content = textOrNull(root, "generatedText");
            if (content == null) {
                content = textOrNull(root, "summary");
            }
            if (content == null) {
                content = textOrNull(root, "contentMarkdown");
            }
            if (content == null) {
                content = textOrNull(root, "content");
            }
            if (content != null) {
                out.put("contentExcerpt", truncate(content, 1200));
            }
            return out;
        }, "已发布微课");
    }

    private String fetchAndProject(
            StudentRequestContext ctx,
            String uri,
            java.util.function.Function<JsonNode, Map<String, Object>> projector,
            String label
    ) {
        String auth = ctx == null ? null : ctx.authorizationHeader();
        if (auth == null || auth.isBlank()) {
            return label + "暂不可读取：当前未携带学生认证上下文。";
        }
        String traceId = ctx.traceId();
        if (traceId == null || traceId.isBlank()) {
            traceId = MDC.get(TraceHeaders.MDC_KEY);
        }
        try {
            RestClient.RequestHeadersSpec<?> spec = client.get()
                    .uri(uri)
                    .header("Authorization", auth);
            if (traceId != null && !traceId.isBlank()) {
                spec = spec.header(TraceHeaders.REQUEST_ID, traceId);
            }
            String deadlineHeader = edu.wfust.learning.common.DeadlineHeaders.sanitizeHeader(
                    org.slf4j.MDC.get(edu.wfust.learning.common.DeadlineHeaders.MDC_KEY));
            if (deadlineHeader != null) {
                spec = spec.header(edu.wfust.learning.common.DeadlineHeaders.HEADER, deadlineHeader);
            }
            String body = spec.retrieve().body(String.class);
            if (body == null || body.isBlank()) {
                return label + "暂无数据。";
            }
            JsonNode tree = json.readTree(body);
            Map<String, Object> projected = projector.apply(tree);
            sanitizeMapInPlace(projected);
            return json.writeValueAsString(projected);
        } catch (RestClientResponseException httpEx) {
            int statusCode = httpEx.getStatusCode().value();
            log.warn("读取 {} 失败（uri={}, status={}）: {}", label, uri, statusCode, httpEx.getMessage());
            if (ctx.isToolGuardEnabled()) {
                if (statusCode == 401 || statusCode == 403) {
                    throw new ClassifiedToolException(
                            ToolErrorCategory.PERMISSION_OR_FATAL,
                            statusCode,
                            "LEARNING_AUTH_" + statusCode,
                            label + "读取鉴权失败（HTTP " + statusCode + "），已阻止重复重试。",
                            httpEx
                    );
                }
                if (statusCode == 408 || statusCode == 429 || statusCode >= 500) {
                    throw httpEx;
                }
            }
            if (statusCode >= 400 && statusCode < 500 && statusCode != 408 && statusCode != 429) {
                String detail = extractClientErrorMessage(httpEx.getResponseBodyAsString());
                if (uri.contains("courseId=")) {
                    return label + "未查询到指定课程（" + detail + "）。请立即省略 course_id 参数（传 null）重新调用以查询全部启用课程，切勿猜测 1 等数字 ID。";
                }
                if (uri.contains("targetId=") || uri.contains("/sections/")) {
                    return label + "未查询到指定记录（" + detail + "）。未知真实数字 ID 时切勿猜测 1、2 等 ID，请改用按概念名称检索。";
                }
                return label + "暂无对应记录（" + detail + "），请如实说明当前尚无有效数据。";
            }
            return label + "当前读取失败（下游学情服务暂不可达），请基于已有图谱或提示继续。";
        } catch (ClassifiedToolException cte) {
            throw cte;
        } catch (Exception ex) {
            log.warn("读取 {} 失败（uri={}）: {}", label, uri, ex.getMessage());
            if (ctx.isToolGuardEnabled() && ex instanceof RuntimeException runtimeEx) {
                throw runtimeEx;
            }
            return label + "当前读取失败（下游学情服务暂不可达），请基于已有图谱或提示继续。";
        }
    }

    private String extractClientErrorMessage(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return "未找到目标记录";
        }
        try {
            String msg = textOrNull(json.readTree(rawBody), "message");
            if (msg != null) {
                return truncate(msg, 80);
            }
        } catch (Exception ignored) {
            // 非 JSON 错误体忽略
        }
        return "未找到目标记录";
    }

    @SuppressWarnings("unchecked")
    private static void sanitizeMapInPlace(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return;
        }
        map.entrySet().removeIf(entry -> isForbiddenKey(entry.getKey()));
        for (Object value : map.values()) {
            if (value instanceof Map<?, ?> nested) {
                sanitizeMapInPlace((Map<String, Object>) nested);
            } else if (value instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> nestedItem) {
                        sanitizeMapInPlace((Map<String, Object>) nestedItem);
                    }
                }
            }
        }
    }

    private static boolean isForbiddenKey(String key) {
        if (key == null) {
            return false;
        }
        return FORBIDDEN_ANSWER_KEYS.contains(key.trim().toLowerCase(Locale.ROOT));
    }

    private static void copyIfPresent(JsonNode src, Map<String, Object> dst, String... fields) {
        if (src == null || src.isMissingNode() || src.isNull()) {
            return;
        }
        for (String field : fields) {
            if (isForbiddenKey(field) || !src.has(field)) {
                continue;
            }
            JsonNode val = src.get(field);
            if (val == null || val.isNull()) {
                continue;
            }
            if (val.isBoolean()) {
                dst.put(field, val.booleanValue());
            } else if (val.isIntegralNumber()) {
                dst.put(field, val.longValue());
            } else if (val.isFloatingPointNumber()) {
                dst.put(field, val.doubleValue());
            } else if (val.isString()) {
                dst.put(field, val.asText());
            }
        }
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        String text = node.path(field).asText(null);
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String truncate(String text, int maxLen) {
        if (text.length() <= maxLen) {
            return text;
        }
        return text.substring(0, maxLen) + "...";
    }
}
