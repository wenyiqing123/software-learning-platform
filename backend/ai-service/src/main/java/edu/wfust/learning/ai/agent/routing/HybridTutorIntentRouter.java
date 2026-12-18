package edu.wfust.learning.ai.agent.routing;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.ModelSettings;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.WorkspaceArtifactIntent;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentJsonHelper;
import edu.wfust.learning.ai.agent.AgentScopeModelFactory;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier;
import edu.wfust.learning.ai.agent.routing.TutorIntent.HintResolution;
import edu.wfust.learning.ai.agent.routing.TutorIntent.ToolGroup;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.RouteSource;
import edu.wfust.learning.ai.client.PythonEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 混合意图识别与动态工具裁剪路由器（Stage 0 显式 / 指令 -> L1 确定性规则 -> L2 轻量模型兜底 -> Fallback）。
 */
@Component
public class HybridTutorIntentRouter {
    private static final Logger log = LoggerFactory.getLogger(HybridTutorIntentRouter.class);

    private static final Pattern SLASH_PREFIX_PATTERN = Pattern.compile("^/([a-zA-Z_-]{1,20})(?:\\s+|$)");
    private static final Pattern HITL_ACTION_PATTERN = Pattern.compile(
            "(记笔记|记一条笔记|保存笔记|保存到笔记|存为笔记|保存成笔记|整理成笔记|整理为笔记|加入笔记|"
                    + "加入闪卡|加到闪卡|创建闪卡|生成闪卡|做成闪卡|"
                    + "加入今日计划|加到今日计划|追加今日计划|加入学习计划|加到学习计划|"
                    + "安排错题复习|优先复习错题|纳入间隔复习)"
    );
    private static final Pattern DOC_PHRASE_PATTERN = Pattern.compile(
            "(学习产物|写入工作区|工作区文件|工作区(?:中|内|里|的)?[^，。！？\\n]{0,12}(?:文件|文档|文本|产物|内容)|"
                    + "(?:修改|改写|替换|重写|更新|覆盖|编辑|清空|写入)[^，。！？\\n]{0,8}(?:工作区|学习产物|工作区文件)|"
                    + "(?:将|把)[^，。！？\\n]{0,16}(?:工作区|文本文件|文件内容|文档内容)[^，。！？\\n]{0,10}(?:修改|改为|改成|替换|重写|更新|覆盖|写入|清空|删除)|"
                    + "复习讲义|高频面试题|复习清单|学习清单|错题清单|"
                    + "知识架构图|思维导图|架构图|流程图|修订|改写|\\.(?:md|mmd|csv|txt)\\b)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern DOC_ARTIFACT_NOUN_PATTERN = Pattern.compile(
            "(?:复习讲义|复习清单|复习提纲|复习手册|复习摘要|复习笔记|学习讲义|学习清单)"
    );
    private static final Pattern PLAN_PHRASE_PATTERN = Pattern.compile(
            "(多步规划|分步计划|学习规划|制定计划|拆解步骤|(?:^|[\\s，,])(?:先|首先).{1,36}(?:再|然后|接着|最后|并(?:生成|整理|加入|保存)))"
    );
    private static final Pattern SOCRATIC_PHRASE_PATTERN = Pattern.compile(
            "(苏格拉底|启发式引导|反问我|考考我|一步步引导|费曼自检|以教促学|用费曼)"
    );
    private static final Pattern CONCEPT_QA_PATTERN = Pattern.compile(
            "(什么是|什么叫|有哪些|是什么|什么意思|核心概念|概念|定义|核心区别|有什么区别|区别|原理|为什么|举例|例子|解释|介绍|对比|比较|作用|流程|组成|包含|怎么|如何|继续讲|讲讲|讲解)"
    );

    private static final String L2_CLASSIFIER_SYSTEM_PROMPT = """
            你是智能化学习平台的轻量意图分类器。请根据学生问题识别主教学意图并严格输出纯 JSON（不要输出解释、前缀或 Markdown 代码围栏）。
            合法意图枚举 intent 仅限以下 6 项：
            - CONCEPT_QA: 纯概念解释、区别对比、原理举例等单步知识问答
            - DOC_AUTHORING: 请求整理生成或修订 .md/.mmd/.csv/.txt 学习讲义、图表或清单
            - LOCAL_FILE_INSPECT: 对照课程知识图谱审阅、检查或改写本地文档
            - DIAGNOSIS_AND_PLAN: 诊断个人薄弱点、掌握度、错题原因、学习路径或制定多步学习规划
            - STUDY_ACTION_HITL: 请求保存个人笔记、加入闪卡、加入今日学习计划或安排错题复习
            - SOCRATIC_OR_FEYNMAN: 希望以反问启发推导、考考自己或进入费曼自检
            JSON 格式：{"intent":"CONCEPT_QA","confidence":0.82,"requiresPlan":false,"reason":"简短中文理由"}
            reason 不超过 40 字。""";

    @FunctionalInterface
    public interface L2IntentClassifier {
        String classify(String systemPrompt, String userPrompt, Duration timeout, int maxTokens);
    }

    private final AgentScopeProperties properties;
    private final ComplexLearningQueryClassifier legacyFanoutClassifier;
    private final ObjectMapper objectMapper;
    private final L2IntentClassifier l2Classifier;

    @Autowired
    public HybridTutorIntentRouter(
            AgentScopeProperties properties,
            ComplexLearningQueryClassifier legacyFanoutClassifier,
            ObjectMapper objectMapper,
            ObjectProvider<AgentScopeModelFactory> modelFactoryProvider,
            ObjectProvider<ModelSettings> modelSettingsProvider
    ) {
        this(
                properties,
                legacyFanoutClassifier,
                objectMapper,
                buildDefaultL2Classifier(
                        modelFactoryProvider == null ? null : modelFactoryProvider.getIfAvailable(),
                        modelSettingsProvider == null ? null : modelSettingsProvider.getIfAvailable()
                )
        );
    }

    public HybridTutorIntentRouter(
            AgentScopeProperties properties,
            ComplexLearningQueryClassifier legacyFanoutClassifier,
            ObjectMapper objectMapper,
            L2IntentClassifier l2Classifier
    ) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.legacyFanoutClassifier = legacyFanoutClassifier == null
                ? new ComplexLearningQueryClassifier(this.properties)
                : legacyFanoutClassifier;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.l2Classifier = l2Classifier;
    }

    private static L2IntentClassifier buildDefaultL2Classifier(
            AgentScopeModelFactory modelFactory,
            ModelSettings modelSettings
    ) {
        if (modelFactory == null || modelSettings == null) {
            return null;
        }
        return (sysPrompt, userPrompt, timeout, maxTokens) -> AgentJsonHelper.invokeSingleTurnText(
                modelFactory,
                modelSettings,
                maxTokens,
                1,
                "TutorIntentClassifierL2",
                sysPrompt,
                userPrompt,
                "intent-router",
                "intent-l2",
                timeout
        );
    }

    public IntentRouteDecision route(AnswerRequest request, StudentRequestContext reqCtx) {
        if (request == null) {
            return buildDecision(TutorIntent.CONCEPT_QA, RouteSource.FALLBACK, 0.50,
                    "空请求使用默认概念问答路由", defaultGroupsFor(TutorIntent.CONCEPT_QA), false, false, false);
        }

        boolean routerEnabled = properties.getIntentRouter().isEnabled();
        if (!routerEnabled) {
            boolean fanout = legacyFanoutClassifier.classify(request).parallelFanout();
            TutorIntent fallbackIntent = fanout ? TutorIntent.DIAGNOSIS_AND_PLAN : TutorIntent.CONCEPT_QA;
            EnumSet<ToolGroup> fullGroups = EnumSet.allOf(ToolGroup.class);
            if (!properties.getWorkspace().isEnabled()) {
                fullGroups.remove(ToolGroup.WORKSPACE_FILE);
            }
            return buildDecision(
                    fallbackIntent,
                    RouteSource.FALLBACK,
                    1.0,
                    fanout ? "路由器已关闭，保持经典并行学情与图谱模式" : "路由器已关闭，保持全工具总控模式",
                    fullGroups,
                    fanout,
                    false,
                    false
            );
        }

        String q = request.effectiveQuestion().trim();
        QuerySignals signals = inspectSignals(request, q);

        // Stage 0: 显式前端 intentHint 或句首 /指令 优先
        HintResolution explicit = resolveExplicitHint(request, q);
        if (explicit != null) {
            return buildExplicitDecision(explicit, request, signals);
        }

        // Stage L1: 确定性规则层（0ms、零 Token）
        IntentRouteDecision l1Decision = evaluateL1Rules(request, signals);
        if (l1Decision != null && l1Decision.confidence() >= properties.getIntentRouter().getL1ConfidenceThreshold()) {
            return l1Decision;
        }

        // Stage L2: 轻量结构化模型兜底分类（4s 超时、思考模型余量可配）
        if (shouldInvokeL2(request, reqCtx, q)) {
            IntentRouteDecision l2Decision = tryClassifyWithL2(request, signals, q);
            if (l2Decision != null) {
                return l2Decision;
            }
        }

        // Stage 3: 确定性安全回退
        if (signals.hasLearnerCue) {
            EnumSet<ToolGroup> groups = EnumSet.of(ToolGroup.LEARNER_CONTEXT, ToolGroup.GRAPH_EVIDENCE);
            return buildDecision(TutorIntent.DIAGNOSIS_AND_PLAN, RouteSource.FALLBACK, 0.55,
                    "回退为个人学情与图谱联动分析", groups, false, false, false);
        }
        return buildDecision(TutorIntent.CONCEPT_QA, RouteSource.FALLBACK, 0.50,
                "未明确匹配规则，安全回退为图谱概念问答", EnumSet.of(ToolGroup.GRAPH_EVIDENCE), false, false, false);
    }

    private IntentRouteDecision buildExplicitDecision(
            HintResolution explicit,
            AnswerRequest request,
            QuerySignals signals
    ) {
        TutorIntent intent = explicit.intent();
        EnumSet<ToolGroup> groups = EnumSet.copyOf(intent.defaultToolGroups());
        boolean requiresPlan = false;
        boolean fanout = false;

        if (intent == TutorIntent.DIAGNOSIS_AND_PLAN) {
            boolean complex = signals.fanoutMatched || (signals.hasLearnerCue && signals.hasGraphCue);
            if (explicit.explicitPlanRequested()) {
                requiresPlan = properties.getPlanner().isEnabled() && request.mode() != QaMode.DIRECT;
                fanout = properties.getFanout().isEnabled() && request.mode() != QaMode.DIRECT && !request.hasAttachments();
                if (signals.hasDocCue || !signals.hasActionCue) {
                    groups.add(ToolGroup.WORKSPACE_FILE);
                }
                if (signals.hasActionCue || !signals.hasDocCue) {
                    groups.add(ToolGroup.HITL_WRITE);
                }
            } else {
                fanout = complex && properties.getFanout().isEnabled();
                requiresPlan = signals.hasPlanCue && properties.getPlanner().isEnabled()
                        && (signals.hasDocCue || signals.hasActionCue);
                if (requiresPlan && signals.hasDocCue) {
                    groups.add(ToolGroup.WORKSPACE_FILE);
                }
                if (requiresPlan && signals.hasActionCue) {
                    groups.add(ToolGroup.HITL_WRITE);
                }
            }
        } else if (intent == TutorIntent.DOC_AUTHORING && (signals.hasLearnerCue || request.hasLocalFiles())) {
            if (signals.hasLearnerCue) {
                groups.add(ToolGroup.LEARNER_CONTEXT);
            }
        } else if (intent == TutorIntent.LOCAL_FILE_INSPECT && signals.hasActionCue) {
            groups.add(ToolGroup.HITL_WRITE);
            requiresPlan = properties.getPlanner().isEnabled();
        }

        String reason = explicit.explicitPlanRequested()
                ? "显式指令 /plan 启用多步学习规划"
                : "采纳显式技能指令「" + intent.label() + "」";
        return buildDecision(intent, RouteSource.EXPLICIT, 1.0, reason, groups,
                fanout, requiresPlan, explicit.suggestFeynmanTab());
    }

    private IntentRouteDecision evaluateL1Rules(AnswerRequest request, QuerySignals signals) {
        if (request.mode() == QaMode.DIRECT) {
            return buildDecision(TutorIntent.CONCEPT_QA, RouteSource.RULE, 0.90,
                    "直答模式仅保留轻量概念问答能力", EnumSet.of(ToolGroup.GRAPH_EVIDENCE), false, false, false);
        }

        if (request.hasLocalFiles()) {
            EnumSet<ToolGroup> groups = EnumSet.of(ToolGroup.GRAPH_EVIDENCE, ToolGroup.WORKSPACE_FILE);
            boolean needPlan = properties.getPlanner().isEnabled() && (signals.hasPlanCue || signals.hasActionCue);
            if (signals.hasActionCue) {
                groups.add(ToolGroup.HITL_WRITE);
            }
            if (signals.hasLearnerCue) {
                groups.add(ToolGroup.LEARNER_CONTEXT);
            }
            return buildDecision(TutorIntent.LOCAL_FILE_INSPECT, RouteSource.RULE, 0.95,
                    "检测到授权引用的本机学习文件，切换至本机对照与修订路由", groups,
                    false, needPlan, false);
        }

        boolean compositeGoal = properties.getPlanner().isEnabled()
                && ((signals.hasLearnerCue && (signals.hasDocCue || signals.hasActionCue))
                || (signals.hasGraphCue && signals.hasDocCue && signals.hasActionCue)
                || (signals.hasPlanCue && (signals.hasLearnerCue || signals.hasGraphCue || signals.hasDocCue || signals.hasActionCue)));
        if (compositeGoal) {
            EnumSet<ToolGroup> groups = EnumSet.of(ToolGroup.LEARNER_CONTEXT, ToolGroup.GRAPH_EVIDENCE);
            if (signals.hasDocCue) {
                groups.add(ToolGroup.WORKSPACE_FILE);
            }
            if (signals.hasActionCue) {
                groups.add(ToolGroup.HITL_WRITE);
            }
            if (!signals.hasDocCue && !signals.hasActionCue) {
                groups.add(ToolGroup.WORKSPACE_FILE);
                groups.add(ToolGroup.HITL_WRITE);
            }
            boolean fanout = (signals.fanoutMatched || (signals.hasLearnerCue && signals.hasGraphCue) || signals.hasPlanCue)
                    && properties.getFanout().isEnabled() && !request.hasAttachments();
            return buildDecision(TutorIntent.DIAGNOSIS_AND_PLAN, RouteSource.RULE, 0.92,
                    "命中多维复合学习目标，启用多步学习规划器", groups,
                    fanout, true, false);
        }

        if (signals.fanoutMatched || (signals.hasLearnerCue && signals.hasGraphCue)) {
            boolean fanout = properties.getFanout().isEnabled() && !request.hasAttachments();
            return buildDecision(TutorIntent.DIAGNOSIS_AND_PLAN, RouteSource.RULE, 0.91,
                    "同时命中个人学情诊断与课程图谱关系维度",
                    EnumSet.of(ToolGroup.LEARNER_CONTEXT, ToolGroup.GRAPH_EVIDENCE),
                    fanout, false, false);
        }

        if (signals.hasActionCue) {
            return buildDecision(TutorIntent.STUDY_ACTION_HITL, RouteSource.RULE, 0.90,
                    "命中笔记、闪卡或学习计划写入请求，挂载 HITL 提案工具",
                    defaultGroupsFor(TutorIntent.STUDY_ACTION_HITL), false, false, false);
        }

        if (signals.hasDocCue) {
            return buildDecision(TutorIntent.DOC_AUTHORING, RouteSource.RULE, 0.90,
                    "命中学习讲义、架构图或清单生成请求，挂载工作区产物工具",
                    defaultGroupsFor(TutorIntent.DOC_AUTHORING), false, false, false);
        }

        if (signals.hasLearnerCue) {
            return buildDecision(TutorIntent.DIAGNOSIS_AND_PLAN, RouteSource.RULE, 0.88,
                    "命中个人掌握度、错题或复习计划查询维度",
                    EnumSet.of(ToolGroup.LEARNER_CONTEXT, ToolGroup.GRAPH_EVIDENCE),
                    false, false, false);
        }

        if (Boolean.TRUE.equals(request.socraticMode()) || signals.hasSocraticCue) {
            boolean suggestFeynman = request.effectiveQuestion().contains("费曼");
            return buildDecision(TutorIntent.SOCRATIC_OR_FEYNMAN, RouteSource.RULE, 0.88,
                    suggestFeynman ? "命中费曼自检或反问启发关键词" : "已启用苏格拉底渐进启发引导模式",
                    defaultGroupsFor(TutorIntent.SOCRATIC_OR_FEYNMAN), false, false, suggestFeynman);
        }

        if (signals.hasConceptCue || !request.entities().isEmpty() || !request.historyEntities().isEmpty()) {
            return buildDecision(TutorIntent.CONCEPT_QA, RouteSource.RULE, 0.85,
                    "命中单步概念辨析与课程图谱溯源维度，动态裁剪写工具",
                    defaultGroupsFor(TutorIntent.CONCEPT_QA), false, false, false);
        }

        return null;
    }

    private boolean shouldInvokeL2(AnswerRequest request, StudentRequestContext reqCtx, String q) {
        AgentScopeProperties.IntentRouter cfg = properties.getIntentRouter();
        if (!cfg.isLlmFallbackEnabled() || l2Classifier == null) {
            return false;
        }
        if (request.mode() == QaMode.DIRECT || request.hasAttachments() || q.length() < 4) {
            return false;
        }
        if (reqCtx != null && reqCtx.remainingTimeout().compareTo(cfg.getL2Timeout().plusSeconds(2)) <= 0) {
            return false;
        }
        return true;
    }

    private IntentRouteDecision tryClassifyWithL2(AnswerRequest request, QuerySignals signals, String q) {
        AgentScopeProperties.IntentRouter cfg = properties.getIntentRouter();
        try {
            String boundedPrompt = "学生提问：" + AgentJsonHelper.truncate(q, 320)
                    + (signals.hasLearnerCue ? "\n附加线索：略含个人学习倾向" : "");
            String raw = l2Classifier.classify(
                    L2_CLASSIFIER_SYSTEM_PROMPT,
                    boundedPrompt,
                    cfg.getL2Timeout(),
                    cfg.getL2MaxTokens()
            );
            JsonNode root = AgentJsonHelper.parseModelJson(objectMapper, raw);
            if (root == null || !root.isObject()) {
                return null;
            }
            TutorIntent parsedIntent = TutorIntent.fromCodeOrNull(AgentJsonHelper.cleanText(root.get("intent")));
            if (parsedIntent == null) {
                return null;
            }
            double conf = root.has("confidence") ? root.get("confidence").asDouble(0.70) : 0.70;
            if (Double.isNaN(conf) || conf < 0.40) {
                return null;
            }
            conf = Math.max(0.40, Math.min(0.99, conf));
            boolean llmPlan = root.has("requiresPlan") && root.get("requiresPlan").asBoolean(false)
                    && properties.getPlanner().isEnabled()
                    && parsedIntent == TutorIntent.DIAGNOSIS_AND_PLAN;
            String reason = AgentJsonHelper.truncate(
                    AgentJsonHelper.cleanText(root.get("reason")), 60);
            if (reason.isBlank()) {
                reason = "轻量语义模型识别为「" + parsedIntent.label() + "」";
            }

            EnumSet<ToolGroup> groups = defaultGroupsFor(parsedIntent);
            if (llmPlan && parsedIntent == TutorIntent.DIAGNOSIS_AND_PLAN) {
                groups.add(ToolGroup.WORKSPACE_FILE);
                groups.add(ToolGroup.HITL_WRITE);
            }
            boolean fanout = parsedIntent == TutorIntent.DIAGNOSIS_AND_PLAN
                    && properties.getFanout().isEnabled()
                    && (signals.fanoutMatched || llmPlan)
                    && !request.hasAttachments();
            return buildDecision(parsedIntent, RouteSource.LLM, conf, reason, groups,
                    fanout, llmPlan, parsedIntent == TutorIntent.SOCRATIC_OR_FEYNMAN && q.contains("费曼"));
        } catch (RuntimeException ex) {
            log.debug("L2 intent classification fell back cleanly: {}", ex.getMessage());
            return null;
        }
    }

    private static HintResolution resolveExplicitHint(AnswerRequest request, String question) {
        HintResolution fromField = TutorIntent.resolveHint(request.intentHint()).orElse(null);
        if (fromField != null) {
            return fromField;
        }
        if (question != null && question.startsWith("/")) {
            Matcher m = SLASH_PREFIX_PATTERN.matcher(question);
            if (m.find()) {
                return TutorIntent.resolveHint(m.group(1)).orElse(null);
            }
        }
        return null;
    }

    private QuerySignals inspectSignals(AnswerRequest request, String q) {
        String safeText = q == null ? "" : q;
        // 剥离纯粹文档产物名词（如“复习清单/复习讲义”），避免误触“复习”等个人学情信号
        String learnerProbeText = DOC_ARTIFACT_NOUN_PATTERN.matcher(safeText).replaceAll("");
        List<String> learnerHits = ComplexLearningQueryClassifier.matchLearnerSignals(learnerProbeText);
        List<String> graphHits = ComplexLearningQueryClassifier.matchGraphSignals(safeText);
        boolean hasLearnerCue = !learnerHits.isEmpty()
                || learnerProbeText.contains("我该")
                || learnerProbeText.contains("我的")
                || learnerProbeText.contains("哪里不会")
                || learnerProbeText.contains("考前检查");
        boolean hasGraphCue = !graphHits.isEmpty();
        List<PythonEntity> hintEntities = request.entities() == null || request.entities().isEmpty()
                ? List.of()
                : request.entities().stream()
                .filter(e -> e != null && !e.isBlank())
                .map(e -> new PythonEntity(e.trim(), e.trim(), "request", 1.0))
                .toList();
        boolean hasDocCue = WorkspaceArtifactIntent.detect(safeText, hintEntities).isPresent()
                || DOC_PHRASE_PATTERN.matcher(safeText).find();
        boolean hasActionCue = HITL_ACTION_PATTERN.matcher(safeText).find();
        boolean hasPlanCue = PLAN_PHRASE_PATTERN.matcher(safeText).find();
        boolean hasSocraticCue = SOCRATIC_PHRASE_PATTERN.matcher(safeText).find();
        boolean hasConceptCue = CONCEPT_QA_PATTERN.matcher(safeText).find();
        boolean legacyFanout = legacyFanoutClassifier.classify(request).parallelFanout();
        boolean fanoutMatched = legacyFanout && (!DOC_ARTIFACT_NOUN_PATTERN.matcher(safeText).find() || hasLearnerCue);
        return new QuerySignals(
                hasLearnerCue, hasGraphCue, hasDocCue, hasActionCue,
                hasPlanCue, hasSocraticCue, hasConceptCue, fanoutMatched
        );
    }

    private EnumSet<ToolGroup> defaultGroupsFor(TutorIntent intent) {
        return EnumSet.copyOf(intent.defaultToolGroups());
    }

    private IntentRouteDecision buildDecision(
            TutorIntent intent,
            RouteSource source,
            double confidence,
            String reason,
            Set<ToolGroup> requestedGroups,
            boolean parallelFanout,
            boolean requiresPlan,
            boolean suggestFeynmanTab
    ) {
        EnumSet<ToolGroup> effectiveGroups = requestedGroups == null || requestedGroups.isEmpty()
                ? EnumSet.of(ToolGroup.GRAPH_EVIDENCE)
                : EnumSet.copyOf(requestedGroups);
        if (!properties.getWorkspace().isEnabled()) {
            effectiveGroups.remove(ToolGroup.WORKSPACE_FILE);
        }
        Set<String> activeTools = TutorIntent.expandTools(effectiveGroups);
        Set<String> prunedTools = TutorIntent.computePrunedTools(activeTools);
        String scrubbedReason = EvidenceAndAntiCheatMiddleware.scrubModelOutput(reason == null ? "" : reason).trim();
        if (scrubbedReason.isBlank()) {
            scrubbedReason = intent.label();
        }
        return new IntentRouteDecision(
                intent,
                source,
                confidence,
                AgentJsonHelper.truncate(scrubbedReason, 100),
                Set.copyOf(effectiveGroups),
                activeTools,
                prunedTools,
                prunedTools.size(),
                TutorIntent.ALL_COORDINATOR_TOOLS.size(),
                parallelFanout,
                requiresPlan && properties.getPlanner().isEnabled(),
                source == RouteSource.EXPLICIT && requiresPlan,
                suggestFeynmanTab
        );
    }

    private record QuerySignals(
            boolean hasLearnerCue,
            boolean hasGraphCue,
            boolean hasDocCue,
            boolean hasActionCue,
            boolean hasPlanCue,
            boolean hasSocraticCue,
            boolean hasConceptCue,
            boolean fanoutMatched
    ) {
    }
}
