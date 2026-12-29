package edu.wfust.learning.ai.agent.pipeline;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.GraphSnapshotPayload;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.ParsedPptxResponse;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PipelineCommitOutcome;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.common.TraceHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * PPT 建课流水线跨服务客户端：
 * 1) 透传 X-Internal-Token 与 X-Request-Id 调用 Bridge /internal/files/parse-pptx-slides；
 * 2) 复用 PythonKnowledgeClient 只读检索 Space 3 既有实体与三元组用于 iter2 Schema 对齐；
 * 3) 透传管理员 JWT、X-Request-Id 与 X-Idempotency-Key 调用 learning-service /api/admin/ppt-pipeline/import-course。
 */
@Component
public class PptPipelineBridgeClient {
    private static final Logger log = LoggerFactory.getLogger(PptPipelineBridgeClient.class);
    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";

    private final RestClient bridgeClient;
    private final RestClient learningClient;
    private final PythonKnowledgeClient knowledgeClient;
    private final ObjectMapper json;
    private final String bridgeInternalToken;

    @Autowired
    public PptPipelineBridgeClient(
            @Value("${python.knowledge.base-url:http://127.0.0.1:8999}") String bridgeBaseUrl,
            @Value("${python.knowledge.internal-token:}") String bridgeInternalToken,
            @Value("${learning.service.base-url:http://127.0.0.1:8081}") String learningBaseUrl,
            @Value("${learning.service.connect-timeout:3s}") Duration connectTimeout,
            AgentScopeProperties properties,
            PythonKnowledgeClient knowledgeClient,
            ObjectMapper json
    ) {
        this(
                buildHttp11Client(bridgeBaseUrl, connectTimeout, Duration.ofSeconds(45)),
                buildHttp11Client(learningBaseUrl, connectTimeout,
                        properties == null ? Duration.ofSeconds(45) : properties.getPptPipeline().getCommitReadTimeout()),
                knowledgeClient,
                json,
                bridgeInternalToken
        );
    }

    public PptPipelineBridgeClient(
            RestClient bridgeClient,
            RestClient learningClient,
            PythonKnowledgeClient knowledgeClient,
            ObjectMapper json,
            String bridgeInternalToken
    ) {
        this.bridgeClient = bridgeClient;
        this.learningClient = learningClient;
        this.knowledgeClient = knowledgeClient;
        this.json = json;
        this.bridgeInternalToken = bridgeInternalToken == null ? "" : bridgeInternalToken.trim();
    }

    private static RestClient buildHttp11Client(String baseUrl, Duration connectTimeout, Duration readTimeout) {
        Duration effectiveConnect = connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()
                ? Duration.ofSeconds(3) : connectTimeout;
        Duration effectiveRead = readTimeout == null || readTimeout.isZero() || readTimeout.isNegative()
                ? Duration.ofSeconds(45) : readTimeout;
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(effectiveConnect)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(effectiveRead);
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    public ParsedPptxResponse parsePptxSlides(String filename, Path filePath, String traceId) {
        if (filePath == null || !java.nio.file.Files.isRegularFile(filePath)) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_PPTX_FILE", "上传的 PPTX 课件临时文件不存在或为空。", true);
        }
        String safeName = (filename == null || filename.isBlank()) ? "courseware.pptx" : filename.trim();
        FileSystemResource resource = new FileSystemResource(filePath) {
            @Override
            public String getFilename() {
                return safeName;
            }
        };
        return sendPptxSlidesResource(resource, traceId);
    }

    public ParsedPptxResponse parsePptxSlides(String filename, byte[] bytes, String traceId) {
        if (bytes == null || bytes.length == 0) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_PPTX_FILE", "上传的 PPTX 课件不能为空。", true);
        }
        String safeName = (filename == null || filename.isBlank()) ? "courseware.pptx" : filename.trim();
        ByteArrayResource resource = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return safeName;
            }
        };
        return sendPptxSlidesResource(resource, traceId);
    }

    private ParsedPptxResponse sendPptxSlidesResource(Resource resource, String traceId) {
        if (bridgeInternalToken.isBlank()) {
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "BRIDGE_INTERNAL_TOKEN_MISSING",
                    "未配置 PYTHON_BRIDGE_INTERNAL_TOKEN，无法调用内部课件解析接口。", false);
        }
        String effectiveTrace = resolveTraceId(traceId);

        MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
        HttpHeaders partHeaders = new HttpHeaders();
        partHeaders.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.presentationml.presentation"));
        multipart.add("file", new HttpEntity<>(resource, partHeaders));

        try {
            RestClient.RequestBodySpec spec = bridgeClient.post()
                    .uri("/internal/files/parse-pptx-slides")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .header(INTERNAL_TOKEN_HEADER, bridgeInternalToken);
            if (effectiveTrace != null) {
                spec = spec.header(TraceHeaders.REQUEST_ID, effectiveTrace);
            }
            ParsedPptxResponse parsed = spec.body(multipart).retrieve().body(ParsedPptxResponse.class);
            if (parsed == null || parsed.slides().isEmpty()) {
                throw new AiFailure(HttpStatus.BAD_REQUEST, "EMPTY_PPTX_SLIDES",
                        "未能从课件中提取到有效幻灯片内容，请检查是否为纯图片或空白 PPTX。", true);
            }
            return parsed;
        } catch (AiFailure known) {
            throw known;
        } catch (RestClientResponseException httpEx) {
            HttpStatus status = HttpStatus.resolve(httpEx.getStatusCode().value());
            String detail = extractDetail(httpEx.getResponseBodyAsString());
            if (status == HttpStatus.BAD_REQUEST) {
                throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_PPTX_FILE",
                        detail != null ? detail : "PPTX 课件格式无效或超出安全限制。", true, httpEx);
            }
            if (status == HttpStatus.UNAUTHORIZED || status == HttpStatus.FORBIDDEN) {
                throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "BRIDGE_AUTH_FAILED",
                        "内部课件解析鉴权失败，请核对 PYTHON_BRIDGE_INTERNAL_TOKEN 配置。", false, httpEx);
            }
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "BRIDGE_UNAVAILABLE",
                    "Python Bridge 课件解析服务暂不可用，请稍后重试。", true, httpEx);
        } catch (Exception ex) {
            log.warn("Bridge parse-pptx-slides call failed [traceId={}]: {}", effectiveTrace, ex.getMessage());
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "BRIDGE_UNAVAILABLE",
                    "Python Bridge 课件解析服务暂不可用，请稍后重试。", true, ex);
        }
    }

    /**
     * 只读导出指定图空间（如 Space 3）拓扑快照用于跨批次先修环路检测、逆边/极性冲突与规范实体消歧；
     * 未配置内部令牌或 Bridge 离线时静默降级为空快照，绝不抛 500 阻断抽取。
     */
    public GraphSnapshotPayload fetchGraphSnapshot(int spaceId, String traceId) {
        int safeSpaceId = spaceId <= 0 ? 3 : spaceId;
        if (bridgeClient == null || bridgeInternalToken.isBlank()) {
            return GraphSnapshotPayload.empty(safeSpaceId);
        }
        String effectiveTrace = resolveTraceId(traceId);
        try {
            RestClient.RequestHeadersSpec<?> spec = bridgeClient.get()
                    .uri("/internal/knowledge/graph-snapshot?spaceId=" + safeSpaceId)
                    .header(INTERNAL_TOKEN_HEADER, bridgeInternalToken);
            if (effectiveTrace != null) {
                spec = spec.header(TraceHeaders.REQUEST_ID, effectiveTrace);
            }
            GraphSnapshotPayload payload = spec.retrieve().body(GraphSnapshotPayload.class);
            return payload == null ? GraphSnapshotPayload.empty(safeSpaceId) : payload;
        } catch (RuntimeException ex) {
            log.info("Space {} graph snapshot unavailable, falling back to local alignment [traceId={}]: {}",
                    safeSpaceId, effectiveTrace, ex.getMessage());
            return GraphSnapshotPayload.empty(safeSpaceId);
        }
    }

    public GraphSnapshotPayload fetchSpace3GraphSnapshot(String traceId) {
        return fetchGraphSnapshot(3, traceId);
    }

    /**
     * 只读查询 Space 3 既有实体与三元组用于 iter2 Schema 对齐与重复度判别；
     * 图库离线时诚实降级为空目录（绝不阻断抽取阶段，由后续提交阶段按 DEGRADED_EXPORT_PENDING 降级导出）。
     */
    public PythonKnowledgeResponse retrieveSpace3ForAlignment(String queryHint, String traceId) {
        if (knowledgeClient == null || queryHint == null || queryHint.isBlank()) {
            return new PythonKnowledgeResponse("", List.of(), List.of(), "", false, "");
        }
        String prev = MDC.get(TraceHeaders.MDC_KEY);
        if (traceId != null && !traceId.isBlank()) {
            MDC.put(TraceHeaders.MDC_KEY, traceId.trim());
        }
        try {
            String trimmed = queryHint.length() > 300 ? queryHint.substring(0, 300) : queryHint;
            return knowledgeClient.retrieve(trimmed, List.of(), List.of(), List.of());
        } catch (KnowledgeServiceUnavailableException | AiFailure unavailable) {
            log.info("Space 3 retrieval unavailable during iter2 alignment [traceId={}]: {}",
                    traceId, unavailable.getMessage());
            return new PythonKnowledgeResponse("", List.of(), List.of(), "", false, "");
        } catch (RuntimeException ex) {
            log.info("Space 3 alignment query skipped [traceId={}]: {}", traceId, ex.getMessage());
            return new PythonKnowledgeResponse("", List.of(), List.of(), "", false, "");
        } finally {
            if (prev != null && !prev.isBlank()) {
                MDC.put(TraceHeaders.MDC_KEY, prev);
            } else {
                MDC.remove(TraceHeaders.MDC_KEY);
            }
        }
    }

    public PipelineCommitOutcome commitCourseToLearningService(
            Map<String, Object> importPayload,
            String authorizationHeader,
            String idempotencyKey,
            String traceId
    ) {
        if (authorizationHeader == null || authorizationHeader.isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "缺少管理员认证凭据，无法提交建课。", true);
        }
        String effectiveTrace = resolveTraceId(traceId);
        try {
            RestClient.RequestBodySpec spec = learningClient.post()
                    .uri("/api/admin/ppt-pipeline/import-course")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", authorizationHeader);
            if (idempotencyKey != null && !idempotencyKey.isBlank()) {
                spec = spec.header("X-Idempotency-Key", idempotencyKey.trim());
            }
            if (effectiveTrace != null) {
                spec = spec.header(TraceHeaders.REQUEST_ID, effectiveTrace);
            }
            PipelineCommitOutcome outcome = spec.body(importPayload).retrieve().body(PipelineCommitOutcome.class);
            if (outcome == null) {
                throw new AiFailure(HttpStatus.BAD_GATEWAY, "LEARNING_IMPORT_FAILED",
                        "学习业务服务建课响应为空。", true);
            }
            return outcome;
        } catch (AiFailure known) {
            throw known;
        } catch (RestClientResponseException httpEx) {
            HttpStatus status = HttpStatus.resolve(httpEx.getStatusCode().value());
            if (status == null) {
                status = HttpStatus.BAD_GATEWAY;
            }
            String detail = extractDetail(httpEx.getResponseBodyAsString());
            throw new AiFailure(status, "LEARNING_IMPORT_FAILED",
                    detail != null ? detail : ("建课提交未能完成（HTTP " + status.value() + "）。"), true, httpEx);
        } catch (Exception ex) {
            log.warn("Learning service import-course failed [traceId={}]: {}", effectiveTrace, ex.getMessage());
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "LEARNING_SERVICE_UNAVAILABLE",
                    "学习业务服务暂不可用，请稍后重试提交建课。", true, ex);
        }
    }

    private static String resolveTraceId(String explicit) {
        if (explicit != null && !explicit.isBlank()) {
            return explicit.trim();
        }
        String mdc = MDC.get(TraceHeaders.MDC_KEY);
        return (mdc != null && !mdc.isBlank()) ? mdc.trim() : null;
    }

    private String extractDetail(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode tree = json.readTree(body);
            for (String key : List.of("message", "detail")) {
                if (tree.hasNonNull(key)) {
                    String val = tree.path(key).asText("").trim();
                    if (!val.isEmpty()) {
                        return val.length() > 180 ? val.substring(0, 180) : val;
                    }
                }
            }
        } catch (Exception ignored) {
            // ignore non-json error bodies
        }
        return null;
    }
}
