package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.KnowledgePromptLinearizer;
import edu.wfust.learning.ai.KnowledgeRetrievalEnhancer;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.runtime.ToolRetryExecutor;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.TraceHeaders;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * 面向 GraphEvidenceCoach 的 3 个只读图谱核查与先修/微课定位工具集合。
 */
@Component
public class GraphEvidenceTools {
    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final LearningContextClient learningClient;
    private volatile ToolRetryExecutor retryExecutor;
    private volatile AgentScopeProperties properties;
    private volatile AgentObservabilityStore observabilityStore;

    @Autowired
    public GraphEvidenceTools(KnowledgeRetrievalEnhancer retrievalEnhancer, LearningContextClient learningClient) {
        this(retrievalEnhancer, learningClient, null);
    }

    public GraphEvidenceTools(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            LearningContextClient learningClient,
            ToolRetryExecutor retryExecutor
    ) {
        this.retrievalEnhancer = retrievalEnhancer;
        this.learningClient = learningClient;
        this.retryExecutor = retryExecutor;
    }

    @Autowired(required = false)
    public void setRetryExecutor(ToolRetryExecutor retryExecutor) {
        this.retryExecutor = retryExecutor;
    }

    @Autowired(required = false)
    public void setProperties(AgentScopeProperties properties) {
        this.properties = properties;
    }

    @Autowired(required = false)
    public void setObservabilityStore(AgentObservabilityStore observabilityStore) {
        this.observabilityStore = observabilityStore;
    }

    private String runGuarded(String toolName, StudentRequestContext ctx, java.util.function.Supplier<String> action) {
        ToolRetryExecutor exec = this.retryExecutor;
        if (exec == null) {
            return action.get();
        }
        return exec.executeForToolString(toolName, ctx, action);
    }

    @Tool(
            name = "retrieve_course_knowledge_graph",
            description = "检索 Space 3 九学科课程知识图谱三元组真实证据与课件溯源。"
    )
    public String retrieveCourseKnowledgeGraph(
            @ToolParam(name = "query", description = "检索问题或核心概念词") String query,
            @ToolParam(name = "entities", required = false, description = "可选候选概念列表，英文逗号分隔") String entitiesCsv,
            StudentRequestContext ctx
    ) {
        if (ctx != null) {
            ctx.markGraphToolCalled();
        }
        return runGuarded("retrieve_course_knowledge_graph", ctx, () -> executeGraphRetrieve(query, entitiesCsv, ctx));
    }

    private String executeGraphRetrieve(String query, String entitiesCsv, StudentRequestContext ctx) {
        String safeQuery = query == null ? "" : query.trim();
        List<String> entities = entitiesCsv == null || entitiesCsv.isBlank()
                ? List.of()
                : Arrays.stream(entitiesCsv.split("[,，]"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        String prevTrace = MDC.get(TraceHeaders.MDC_KEY);
        if (ctx != null && ctx.traceId() != null && !ctx.traceId().isBlank()) {
            MDC.put(TraceHeaders.MDC_KEY, ctx.traceId());
        }
        try {
            PythonKnowledgeResponse rawResponse = retrievalEnhancer.retrieve(
                    safeQuery, entities, List.of(), List.of(), false);
            if (rawResponse == null) {
                KnowledgeServiceUnavailableException missing =
                        new KnowledgeServiceUnavailableException("知识检索服务响应为空", null);
                if (ctx != null) {
                    ctx.markKnowledgeUnavailable(missing);
                }
                return "知识图谱服务暂不可用（空响应），禁止编造三元组。";
            }
            AgentScopeProperties.Faithfulness fCfg = properties == null ? null : properties.getFaithfulness();
            CragRetrievalGateSupport.GatedOutcome gated = CragRetrievalGateSupport.apply(
                    safeQuery,
                    entities,
                    rawResponse,
                    fCfg,
                    rewritten -> retrievalEnhancer.retrieve(rewritten, entities, List.of(), List.of(), false)
            );
            PythonKnowledgeResponse response = gated.response();
            if (ctx != null) {
                ctx.emitTrace("crag_action", gated.toSseMap(ctx.traceId()));
                if (observabilityStore != null) {
                    observabilityStore.recordCragAction(gated.action());
                }
                int before = ctx.allowedTriples().size();
                ctx.recordKnowledge(response);
                if (ctx.allowedTriples().size() > before) {
                    ctx.emitTrace("knowledge", TutorAgentOrchestrator.buildKnowledgeEventPayload(null, ctx));
                }
            }
            if (!response.hasEvidence() || response.triples() == null || response.triples().isEmpty()) {
                return "当前课程知识图谱未检索到「" + safeQuery + "」的真实三元组证据，禁止编造三元组。";
            }
            List<PythonTriple> triples = ctx != null ? ctx.allowedTriples() : response.triples();
            int limit = Math.min(triples.size(), 12);
            StringBuilder sb = new StringBuilder("检索到 ")
                    .append(response.triples().size())
                    .append(" 条真实课程知识图谱三元组（已按主题分组与认知顺序编排，请用 [序号] 标注引用）：\n")
                    .append(KnowledgePromptLinearizer.formatGroupedDualSource(
                            safeQuery, triples.subList(0, limit), 1, true));
            return sb.toString().trim();
        } catch (KnowledgeServiceUnavailableException unavailable) {
            if (ctx != null) {
                ctx.markKnowledgeUnavailable(unavailable);
            }
            throw unavailable;
        } finally {
            if (prevTrace == null || prevTrace.isBlank()) {
                MDC.remove(TraceHeaders.MDC_KEY);
            } else {
                MDC.put(TraceHeaders.MDC_KEY, prevTrace);
            }
        }
    }

    @Tool(
            name = "get_prerequisite_path",
            description = "根据已核实的知识点正整数 ID 查询学生在当前课程拓扑中的先修依赖链路。未知真实 ID 时切勿猜测 1、2 等数字，请优先使用 retrieve_course_knowledge_graph 按概念名称检索。"
    )
    public String getPrerequisitePath(
            @ToolParam(name = "knowledge_point_id", description = "已知真实目标知识点 ID（切勿自行猜测 1、2 等数字）") Long knowledgePointId,
            StudentRequestContext ctx
    ) {
        return runGuarded("get_prerequisite_path", ctx, () -> learningClient.getPrerequisitePath(ctx, knowledgePointId));
    }

    @Tool(
            name = "get_published_micro_lesson",
            description = "按已核实的课程 ID 与小节 ID 获取教师审核已发布的课程微课要点内容。未知真实 ID 时切勿猜测 1。"
    )
    public String getPublishedMicroLesson(
            @ToolParam(name = "course_id", description = "已知真实课程 ID") Long courseId,
            @ToolParam(name = "section_id", description = "已知真实课程小节 ID") Long sectionId,
            StudentRequestContext ctx
    ) {
        return runGuarded("get_published_micro_lesson", ctx, () -> learningClient.getPublishedMicroLesson(ctx, courseId, sectionId));
    }
}
