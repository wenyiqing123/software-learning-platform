package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposal;
import edu.wfust.learning.common.TraceHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 面向已批准 HITL 提案的下游写操作客户端：
 * 严格透传当前学生 JWT、X-Request-Id 与 X-Idempotency-Key 调用 learning-service，
 * 复用业务库既有的事务锁序、归属权防作弊校验与 Redis 缓存失效闭环。
 */
@Component
public class LearningWriteClient {
    private static final Logger log = LoggerFactory.getLogger(LearningWriteClient.class);

    public record ExecutionOutcome(Long resourceId, String resultSummary, String targetPath) {
    }

    private final RestClient client;
    private final ObjectMapper json;

    @Autowired
    public LearningWriteClient(
            @Value("${learning.service.base-url:http://127.0.0.1:8081}") String baseUrl,
            @Value("${learning.service.connect-timeout:3s}") Duration connectTimeout,
            @Value("${learning.service.read-timeout:8s}") Duration readTimeout,
            ObjectMapper json
    ) {
        this(buildDefaultRestClient(baseUrl, connectTimeout, readTimeout), json);
    }

    LearningWriteClient(RestClient client, ObjectMapper json) {
        this.client = client;
        this.json = json;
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

    public ExecutionOutcome executeApprovedProposal(
            HitlProposal proposal,
            Map<String, Object> effectivePayload,
            String authorizationHeader,
            String traceId
    ) {
        if (authorizationHeader == null || authorizationHeader.isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "缺少学生认证凭据，无法执行写入操作。", true);
        }
        String effectiveTrace = (traceId == null || traceId.isBlank()) ? MDC.get(TraceHeaders.MDC_KEY) : traceId;
        Map<String, Object> payload = effectivePayload == null ? Map.of() : effectivePayload;
        return switch (proposal.actionType()) {
            case CREATE_LEARNING_NOTE -> createLearningNote(proposal.proposalId(), payload, authorizationHeader, effectiveTrace);
            case CREATE_FLASHCARD -> enqueueFlashcard(proposal.proposalId(), payload, authorizationHeader, effectiveTrace);
            case ADD_STUDY_PLAN_ITEM -> addStudyPlanItem(proposal.proposalId(), payload, authorizationHeader, effectiveTrace);
            case SCHEDULE_WRONG_REVIEW -> prioritizeWrongReview(proposal.proposalId(), payload, authorizationHeader, effectiveTrace);
            case WORKSPACE_WRITE, WORKSPACE_PATCH -> throw new AiFailure(
                    HttpStatus.BAD_REQUEST, "INVALID_HITL_TARGET", "工作区文件操作应由本地沙箱服务执行。", true);
        };
    }

    /**
     * 将学生沙箱工作区文件一键转存为个人学习笔记，透传 JWT 与 X-Request-Id。
     */
    public ExecutionOutcome createNoteFromWorkspace(
            Long knowledgePointId,
            String title,
            String content,
            List<String> tags,
            String authorizationHeader,
            String traceId
    ) {
        if (authorizationHeader == null || authorizationHeader.isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "缺少学生认证凭据，无法转存学习笔记。", true);
        }
        String effectiveTrace = (traceId == null || traceId.isBlank()) ? MDC.get(TraceHeaders.MDC_KEY) : traceId;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("knowledgePointId", knowledgePointId);
        payload.put("title", stringValue(title, "工作区学习产物"));
        payload.put("content", stringValue(content, ""));
        if (tags != null && !tags.isEmpty()) {
            payload.put("tags", tags);
        }
        String idempotencyKey = "ws-note-" + java.util.UUID.randomUUID().toString().replace("-", "");
        return createLearningNote(idempotencyKey, payload, authorizationHeader, effectiveTrace);
    }

    private ExecutionOutcome createLearningNote(
            String proposalId,
            Map<String, Object> payload,
            String authHeader,
            String traceId
    ) {
        Long pointId = positiveLong(payload.get("knowledgePointId"));
        Long sectionId = pointId != null ? null : positiveLong(payload.get("sectionId"));
        if (pointId == null && sectionId == null) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_HITL_PAYLOAD", "笔记提案缺少有效知识点或小节编号。", true);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        if (pointId != null) {
            body.put("knowledgePointId", pointId);
        } else {
            body.put("sectionId", sectionId);
        }
        body.put("title", stringValue(payload.get("title"), "课程概念总结"));
        body.put("content", stringValue(payload.get("content"), ""));
        Object rawTags = payload.get("tags");
        if (rawTags instanceof List<?> tagList && !tagList.isEmpty()) {
            body.put("tags", tagList.stream().map(String::valueOf).limit(6).toList());
        }
        JsonNode res = postJson("/api/learning/notes", body, proposalId, authHeader, traceId);
        Long noteId = res != null && res.hasNonNull("id") ? res.path("id").asLong() : null;
        String target = pointId != null ? "/notes?knowledgePointId=" + pointId : "/notes?sectionId=" + sectionId;
        String summary = "已创建个人学习笔记「" + body.get("title") + "」" + (noteId != null ? "（笔记编号 #" + noteId + "）" : "");
        return new ExecutionOutcome(noteId, summary, target);
    }

    private ExecutionOutcome enqueueFlashcard(
            String proposalId,
            Map<String, Object> payload,
            String authHeader,
            String traceId
    ) {
        Long pointId = positiveLong(payload.get("knowledgePointId"));
        if (pointId == null) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_HITL_PAYLOAD", "闪卡提案缺少有效知识点编号。", true);
        }
        JsonNode res = postJson("/api/flashcards/" + pointId + "/queue", Map.of(), proposalId, authHeader, traceId);
        String kpName = res != null && res.hasNonNull("name")
                ? res.path("name").asText()
                : stringValue(payload.get("knowledgePointName"), "目标知识点");
        String summary = "已将「" + kpName + "」加入概念闪卡立即回忆队列";
        return new ExecutionOutcome(pointId, summary, "/flashcards?knowledgePointId=" + pointId);
    }

    private ExecutionOutcome addStudyPlanItem(
            String proposalId,
            Map<String, Object> payload,
            String authHeader,
            String traceId
    ) {
        String taskType = stringValue(payload.get("taskType"), "PRACTICE").toUpperCase(java.util.Locale.ROOT);
        Long targetId = positiveLong(payload.get("targetId"));
        Long pointId = positiveLong(payload.get("knowledgePointId"));
        Integer minutes = positiveInt(payload.get("minutes"));
        String reason = stringValue(payload.get("reason"), "结合当前薄弱点与图谱路径建议巩固");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", taskType);
        if (targetId != null) {
            body.put("targetId", targetId);
        }
        if (pointId != null) {
            body.put("knowledgePointId", pointId);
        }
        if (minutes != null) {
            body.put("minutes", Math.max(5, Math.min(60, minutes)));
        }
        body.put("reason", reason);

        JsonNode res = postJson("/api/study-plans/today/items", body, proposalId, authHeader, traceId);
        JsonNode task = res != null && res.has("task") ? res.path("task") : res;
        Long taskId = task != null && task.hasNonNull("id") ? task.path("id").asLong() : null;
        String taskTitle = task != null && task.hasNonNull("title")
                ? task.path("title").asText()
                : stringValue(payload.get("targetTitle"), "专项学习任务");
        boolean alreadyExists = res != null && res.path("alreadyExists").asBoolean(false);
        String summary = alreadyExists
                ? "今日学习计划中已包含「" + taskTitle + "」"
                : "已将「" + taskTitle + "」加入今日学习计划";
        return new ExecutionOutcome(taskId, summary, "/study-plan");
    }

    private ExecutionOutcome prioritizeWrongReview(
            String proposalId,
            Map<String, Object> payload,
            String authHeader,
            String traceId
    ) {
        Long wrongId = positiveLong(payload.get("wrongQuestionId"));
        if (wrongId == null) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_HITL_PAYLOAD", "错题复习提案缺少有效错题编号。", true);
        }
        JsonNode res = postJson("/api/spaced-reviews/" + wrongId + "/prioritize", Map.of(), proposalId, authHeader, traceId);
        Long returnedWrongId = res != null && res.hasNonNull("wrongQuestionId") ? res.path("wrongQuestionId").asLong() : wrongId;
        String kpName = stringValue(payload.get("knowledgePointName"), "错题");
        String summary = "已将该「" + kpName + "」错题优先设为立即复习状态";
        return new ExecutionOutcome(returnedWrongId, summary, "/review?wrongQuestionId=" + returnedWrongId);
    }

    private JsonNode postJson(
            String uri,
            Object body,
            String idempotencyKey,
            String authHeader,
            String traceId
    ) {
        try {
            RestClient.RequestBodySpec spec = client.post()
                    .uri(uri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", authHeader)
                    .header("X-Idempotency-Key", idempotencyKey);
            if (traceId != null && !traceId.isBlank()) {
                spec = spec.header(TraceHeaders.REQUEST_ID, traceId);
            }
            String raw = spec.body(body).retrieve().body(String.class);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return json.readTree(raw);
        } catch (RestClientResponseException httpEx) {
            HttpStatus status = HttpStatus.resolve(httpEx.getStatusCode().value());
            if (status == null) {
                status = HttpStatus.BAD_GATEWAY;
            }
            String detail = extractRemoteMessage(httpEx.getResponseBodyAsString());
            if (detail == null) {
                detail = switch (status) {
                    case NOT_FOUND -> "对应学习资源不存在、无权操作或已停用。";
                    case CONFLICT -> "当前学习状态冲突，暂无需重复执行该操作。";
                    case UNAUTHORIZED -> "登录状态已失效，请重新登录后重试。";
                    case FORBIDDEN -> "当前账号无权执行该操作。";
                    default -> "下游学习服务未能完成本次写入（HTTP " + status.value() + "）。";
                };
            }
            throw new AiFailure(status, "HITL_EXECUTION_FAILED", detail, true);
        } catch (AiFailure known) {
            throw known;
        } catch (Exception ex) {
            log.warn("HITL write request failed (uri={}): {}", uri, ex.getMessage());
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "LEARNING_WRITE_UNAVAILABLE",
                    "学习业务服务暂不可用，本次确认操作未能落库，请稍后重试。", true);
        }
    }

    private String extractRemoteMessage(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return null;
        }
        try {
            JsonNode tree = json.readTree(responseBody);
            for (String field : List.of("message", "detail")) {
                if (tree.hasNonNull(field)) {
                    String text = tree.path(field).asText("").trim();
                    if (!text.isEmpty()) {
                        return text.length() > 160 ? text.substring(0, 160) : text;
                    }
                }
            }
        } catch (Exception ignored) {
            // 忽略非 JSON 错误体
        }
        return null;
    }

    static Long positiveLong(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number num) {
            long v = num.longValue();
            return v > 0 ? v : null;
        }
        try {
            long v = Long.parseLong(String.valueOf(raw).trim());
            return v > 0 ? v : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static Integer positiveInt(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number num) {
            int v = num.intValue();
            return v > 0 ? v : null;
        }
        try {
            int v = Integer.parseInt(String.valueOf(raw).trim());
            return v > 0 ? v : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String stringValue(Object raw, String fallback) {
        if (raw == null) {
            return fallback;
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? fallback : text;
    }
}
