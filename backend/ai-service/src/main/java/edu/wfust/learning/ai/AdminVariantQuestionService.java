package edu.wfust.learning.ai;

import edu.wfust.learning.ai.AdminVariantQuestionModels.GenerateVariantDraftsRequest;
import edu.wfust.learning.ai.AdminVariantQuestionModels.GenerateVariantDraftsResponse;
import edu.wfust.learning.ai.agent.AgentJsonHelper;
import edu.wfust.learning.ai.agent.InputGuardAndBudgetMiddleware;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.KgMisconceptionInjector.TripleFact;
import edu.wfust.learning.common.pedagogy.VariantQuestionDraftSynthesizer;
import edu.wfust.learning.common.pedagogy.VariantQuestionDraftSynthesizer.BloomLevel;
import edu.wfust.learning.common.pedagogy.VariantQuestionDraftSynthesizer.VariantQuestionDraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 教师端图谱约束变式题与迷思干扰项草稿工厂服务（参考 KAQG / KGQuest / KGGDG 2025）。
 * 严守“未经教师审校绝不写入正式题库”原则：仅输出直接兼容 V12 DRAFT 版本的候选 JSON 草稿。
 */
@Service
public class AdminVariantQuestionService {

    private static final Logger log = LoggerFactory.getLogger(AdminVariantQuestionService.class);
    static final int REFINE_MAX_TOKENS = 768;

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final AiModelClient modelClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public AdminVariantQuestionService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            @Qualifier("aiModelClient") AiModelClient modelClient,
            ObjectMapper objectMapper
    ) {
        this.retrievalEnhancer = retrievalEnhancer;
        this.modelClient = modelClient;
        this.objectMapper = objectMapper;
    }

    public GenerateVariantDraftsResponse generateDrafts(GenerateVariantDraftsRequest request) {
        String kpName = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(request.knowledgePointName()).strip();
        BloomLevel bloom = BloomLevel.parseOrDefault(request.bloomLevel());
        int count = request.count() == null ? 3 : Math.max(1, Math.min(5, request.count()));

        List<TripleFact> triples = fetchTopicTriples(kpName);
        if (triples.isEmpty()) {
            return new GenerateVariantDraftsResponse(
                    request.courseId(),
                    request.knowledgePointId(),
                    kpName,
                    bloom.name(),
                    AdminVariantQuestionModels.SOURCE_RULE_FALLBACK,
                    0,
                    List.of(),
                    List.of(),
                    "当前知识点在课程图谱中暂未检索到可用三元组，未生成虚拟题目；请先核实知识图谱实体名或手工编题。"
            );
        }

        List<VariantQuestionDraft> baseDrafts = VariantQuestionDraftSynthesizer.synthesize(
                request.courseId(),
                request.knowledgePointId(),
                kpName,
                bloom.name(),
                count,
                triples
        );

        String source = AdminVariantQuestionModels.SOURCE_RULE_FALLBACK;
        List<VariantQuestionDraft> finalDrafts = baseDrafts;
        if (!baseDrafts.isEmpty() && modelClient != null && modelClient.settings() != null && modelClient.settings().configured()) {
            List<VariantQuestionDraft> refined = tryRefineStemsWithLlm(kpName, bloom, baseDrafts);
            if (refined != null) {
                finalDrafts = refined;
                source = AdminVariantQuestionModels.SOURCE_LLM_REFINED;
            }
        }

        List<Map<String, Object>> importRows = finalDrafts.stream()
                .map(VariantQuestionDraft::toV12ImportRow)
                .toList();

        return new GenerateVariantDraftsResponse(
                request.courseId(),
                request.knowledgePointId(),
                kpName,
                bloom.name(),
                source,
                triples.size(),
                finalDrafts,
                importRows,
                "已基于 " + triples.size() + " 条图谱关系生成 " + finalDrafts.size()
                        + " 道变式题草稿（未入库、未发布），请教师审校后导入 V12 草稿版本。"
        );
    }

    private List<TripleFact> fetchTopicTriples(String kpName) {
        if (retrievalEnhancer == null) {
            return List.of();
        }
        try {
            PythonKnowledgeResponse resp = retrievalEnhancer.retrieve(
                    kpName, List.of(kpName), List.of(), List.of(), true);
            if (resp == null || resp.triples().isEmpty()) {
                return List.of();
            }
            List<TripleFact> facts = new ArrayList<>();
            for (PythonTriple t : resp.triples()) {
                if (t == null || t.subject() == null || t.predicate() == null || t.object() == null) {
                    continue;
                }
                if (!t.subject().isBlank() && !t.predicate().isBlank() && !t.object().isBlank()) {
                    facts.add(new TripleFact(t.subject(), t.predicate(), t.object()));
                }
                if (facts.size() >= 12) {
                    break;
                }
            }
            return facts;
        } catch (RuntimeException ex) {
            log.info("Variant question factory graph retrieval degraded: {}", ex.getMessage());
            return List.of();
        }
    }

    private List<VariantQuestionDraft> tryRefineStemsWithLlm(
            String kpName,
            BloomLevel bloom,
            List<VariantQuestionDraft> baseDrafts
    ) {
        try {
            int configured = modelClient.settings().maxTokens();
            int budget = configured > 0 ? Math.min(REFINE_MAX_TOKENS, configured) : REFINE_MAX_TOKENS;
            String sysPrompt = """
                    你是软件工程课程命题润色助手。请在不改变正确选项与干扰项事实含义的前提下，仅将给定题干润色得更自然清晰、符合指定的布鲁姆认知层次。
                    严禁输出答案提示，严禁修改 draftId。
                    严格输出 JSON 数组：[{"draftId":"vd-1","stem":"润色后的题干"}]
                    """.strip();

            StringBuilder userPrompt = new StringBuilder();
            userPrompt.append("知识点：").append(kpName)
                    .append("\n认知层次：").append(bloom.label()).append("（").append(bloom.focus()).append("）\n待润色题干：\n");
            for (VariantQuestionDraft d : baseDrafts) {
                userPrompt.append("- ").append(d.draftId()).append(" | 关系：").append(d.sourceTriple())
                        .append(" | 原题干：").append(d.stem()).append('\n');
            }
            var response = modelClient.call(userPrompt.toString(), sysPrompt, budget);
            String raw = response == null || response.getResult() == null || response.getResult().getOutput() == null
                    ? "" : response.getResult().getOutput().getText();
            JsonNode root = AgentJsonHelper.parseModelJson(objectMapper, raw);
            if (root == null || !root.isArray()) {
                return null;
            }
            Map<String, String> refinedStems = new java.util.HashMap<>();
            for (JsonNode item : root) {
                String id = AgentJsonHelper.cleanText(item.get("draftId"));
                String stem = AgentJsonHelper.cleanText(item.get("stem"));
                if (!id.isBlank() && stem.length() >= 10 && stem.length() <= 240) {
                    refinedStems.put(id, stem);
                }
            }
            if (refinedStems.isEmpty()) {
                return null;
            }
            List<VariantQuestionDraft> updated = new ArrayList<>(baseDrafts.size());
            for (VariantQuestionDraft d : baseDrafts) {
                String newStem = refinedStems.getOrDefault(d.draftId(), d.stem());
                updated.add(new VariantQuestionDraft(
                        d.draftId(), d.courseId(), d.knowledgePointId(), d.type(), newStem,
                        d.options(), d.answer(), d.explanation(), d.difficulty(), d.bloomLevel(),
                        d.sourceTriple(), d.difficultySignals(), d.distractorRationales()
                ));
            }
            return updated;
        } catch (RuntimeException ex) {
            log.info("Variant question stem refinement degraded to rule templates: {}", ex.getMessage());
            return null;
        }
    }
}
