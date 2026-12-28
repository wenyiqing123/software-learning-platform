package edu.wfust.learning.ai.agent.scaffold;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.EpisodicMemorySnapshot;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.EpisodicMisconceptionEntry;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldSessionState;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.QualifierInput;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.PedagogicalMove;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.TargetMissingLink;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.UnderstandingAssessmentInput;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.UnderstandingAssessmentResult;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 理解证据驱动的自适应追问—解释策略引擎（EAPD + LAS-SRL + AMS）：
 * - 零额外模型调用、毫秒级响应；
 * - 严格豁免 DOC_AUTHORING / LOCAL_FILE_INSPECT / STUDY_ACTION_HITL / Plan-and-Execute 与 /feynman；
 * - 依据三元组级理解证据度 U 与交互摩擦负荷度 L 在五档教学动作间确定性路由，对概念追问执行最多 2 轮硬熔断，同时保留客观题防套答案底线。
 */
@Component
public class AdaptiveMetacognitiveScaffoldPolicy {
    private static final Pattern OPTION_MARKER_PATTERN = Pattern.compile("(?m)(?:^|[\\s\\n])[A-D][\\.、．\\)）]");
    private static final Pattern BLANK_MARKER_PATTERN = Pattern.compile("（\\s*）|\\(\\s*\\)|_{3,}");
    private static final Pattern DIRECT_ANSWER_REQUEST_PATTERN =
            Pattern.compile("直接给答案|直接告诉我答案|选哪个|选什么|答案是什么|帮我选|帮我做这道题|标准答案");
    private static final Pattern STALL_SIGNAL_PATTERN =
            Pattern.compile("不会|不懂|不明白|卡住|不知道怎么想|太难|给点提示|提示一下|没思路|还是不会|想不到");
    private static final Pattern EXPLICIT_UNDERSTOOD_PATTERN =
            Pattern.compile("我已理解|我懂了|明白了.*总结|请给出完整总结|总结一下");
    private static final Pattern RELATIONAL_INQUIRY_PATTERN =
            Pattern.compile("为什么|如何|怎么|区别|异同|联系|关系|影响|导致|原理|对比|机制|关联|如果");
    private static final Pattern OBJECTIVE_FOLLOWUP_PATTERN =
            Pattern.compile("(?i)(?:这道题|本题|哪项|哪个选项|选\\s*[A-D]|[A-D]\\s*(?:项|选项|对吗|对不对|正确|错误))");
    private static final int MAX_VERIFIED_HISTORY = 12;

    private final AclSafeRedisScaffoldStateStore stateStore;
    private final AgentScopeProperties properties;
    private final Clock clock;
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;

    public AdaptiveMetacognitiveScaffoldPolicy(AclSafeRedisScaffoldStateStore stateStore) {
        this(stateStore, new AgentScopeProperties(), Clock.systemUTC(), null);
    }

    AdaptiveMetacognitiveScaffoldPolicy(AclSafeRedisScaffoldStateStore stateStore, Clock clock) {
        this(stateStore, new AgentScopeProperties(), clock, null);
    }

    public AdaptiveMetacognitiveScaffoldPolicy(
            AclSafeRedisScaffoldStateStore stateStore,
            ObjectProvider<AgentScopeProperties> propertiesProvider
    ) {
        this(
                stateStore,
                propertiesProvider == null ? new AgentScopeProperties() : propertiesProvider.getIfAvailable(AgentScopeProperties::new),
                Clock.systemUTC(),
                null
        );
    }

    @Autowired
    public AdaptiveMetacognitiveScaffoldPolicy(
            AclSafeRedisScaffoldStateStore stateStore,
            ObjectProvider<AgentScopeProperties> propertiesProvider,
            ObjectProvider<AclSafeRedisEpisodicMemoryStore> episodicMemoryProvider
    ) {
        this(
                stateStore,
                propertiesProvider == null ? new AgentScopeProperties() : propertiesProvider.getIfAvailable(AgentScopeProperties::new),
                Clock.systemUTC(),
                episodicMemoryProvider == null ? null : episodicMemoryProvider.getIfAvailable()
        );
    }

    public AdaptiveMetacognitiveScaffoldPolicy(
            AclSafeRedisScaffoldStateStore stateStore,
            AgentScopeProperties properties,
            Clock clock
    ) {
        this(stateStore, properties, clock, null);
    }

    public AdaptiveMetacognitiveScaffoldPolicy(
            AclSafeRedisScaffoldStateStore stateStore,
            AgentScopeProperties properties,
            Clock clock,
            AclSafeRedisEpisodicMemoryStore episodicMemoryStore
    ) {
        this.stateStore = stateStore;
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.episodicMemoryStore = episodicMemoryStore;
    }

    public AclSafeRedisScaffoldStateStore stateStore() {
        return stateStore;
    }

    public ScaffoldDecision evaluate(
            AnswerRequest request,
            String userId,
            String sessionId,
            IntentRouteDecision route,
            boolean hasExecutionPlan,
            boolean isSocraticGuidanceTurn,
            List<PythonTriple> retrievedTriples
    ) {
        return evaluate(request, userId, sessionId, route, hasExecutionPlan, isSocraticGuidanceTurn,
                retrievedTriples, null, List.of());
    }

    public ScaffoldDecision evaluate(
            AnswerRequest request,
            String userId,
            String sessionId,
            IntentRouteDecision route,
            boolean hasExecutionPlan,
            boolean isSocraticGuidanceTurn,
            List<PythonTriple> retrievedTriples,
            LearnerScaffoldSignal signal
    ) {
        return evaluate(request, userId, sessionId, route, hasExecutionPlan, isSocraticGuidanceTurn,
                retrievedTriples, signal, List.of());
    }

    public ScaffoldDecision evaluate(
            AnswerRequest request,
            String userId,
            String sessionId,
            IntentRouteDecision route,
            boolean hasExecutionPlan,
            boolean isSocraticGuidanceTurn,
            List<PythonTriple> retrievedTriples,
            LearnerScaffoldSignal signal,
            List<String> feynmanMissingLinkKeys
    ) {
        // 优先级 0：严格豁免写/改/Plan/HITL/localFiles 与非苏格拉底 /feynman
        if (request == null || hasExecutionPlan || request.hasLocalFiles()) {
            return ScaffoldDecision.none();
        }
        if (route != null) {
            TutorIntent intent = route.intent();
            if (intent == TutorIntent.DOC_AUTHORING
                    || intent == TutorIntent.LOCAL_FILE_INSPECT
                    || intent == TutorIntent.STUDY_ACTION_HITL) {
                return ScaffoldDecision.none();
            }
            if (intent == TutorIntent.SOCRATIC_OR_FEYNMAN && !isSocraticGuidanceTurn) {
                return ScaffoldDecision.none();
            }
        }

        String question = request.effectiveQuestion() == null ? "" : request.effectiveQuestion().trim();
        String override = request.pedagogicalOverride();
        int maxProbeTurns = properties.getScaffolding().getMaxProbeTurns();
        boolean autoZpdEnabled = properties.getScaffolding().isAutoZpdProbeEnabled();

        ScaffoldSessionState rawPrev = (stateStore == null)
                ? null
                : stateStore.load(userId, sessionId).orElse(null);

        boolean topicSwitched = isTopicSwitched(rawPrev, question, retrievedTriples, override);
        MetacognitiveStage previousStage = (rawPrev == null || topicSwitched)
                ? MetacognitiveStage.NONE
                : rawPrev.stageEnum();
        boolean prevActive = rawPrev != null && !topicSwitched && previousStage.isActiveGuidance();
        int prevStallCount = (rawPrev == null || topicSwitched) ? 0 : Math.max(0, rawPrev.stallCount());
        int prevProbeTurns = (rawPrev == null || topicSwitched) ? 0 : Math.max(0, rawPrev.probeTurnCount());
        int prevTurnsInCycle = (rawPrev == null || topicSwitched) ? 0 : Math.max(0, rawPrev.turnsInCycle());
        int completedCycles = rawPrev == null ? 0 : Math.max(0, rawPrev.completedCycles());
        int userDirectSkipCount = rawPrev == null ? 0 : Math.max(0, rawPrev.userDirectSkipCount());
        Set<String> priorVerifiedKeys = (rawPrev == null || topicSwitched)
                ? Set.of()
                : new LinkedHashSet<>(rawPrev.verifiedLinkKeys());
        String lastFocusEntity = (rawPrev == null || topicSwitched) ? "" : (rawPrev.lastEntity() == null ? "" : rawPrev.lastEntity());

        boolean automationBias = detectAutomationBias(question);
        boolean guarded = automationBias || (prevActive && rawPrev.automationBiasGuarded());
        boolean isStall = detectStallSignal(question, prevActive);

        List<EvidenceTripleInput> evidenceInputs = toEvidenceTripleInputs(retrievedTriples);
        UnderstandingAssessmentResult assessment = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        question,
                        lastFocusEntity,
                        evidenceInputs,
                        priorVerifiedKeys,
                        feynmanMissingLinkKeys == null ? List.of() : feynmanMissingLinkKeys,
                        signal == null ? null : signal.focusConceptMastery()
                )
        );

        EpisodicMisconceptionEntry matchedEpisodicEntry = null;
        if (episodicMemoryStore != null
                && properties.getScaffolding().isEpisodicMemoryEnabled()
                && userId != null && !userId.isBlank()
                && !"__anon__".equals(userId.trim())
                && !"anonymous".equalsIgnoreCase(userId.trim())) {
            try {
                EpisodicMemorySnapshot episodicSnapshot = episodicMemoryStore.loadSnapshot(userId);
                if (!isStall && assessment.misconceptions().isEmpty()
                        && !assessment.newlyVerifiedLinkKeys().isEmpty()
                        && !episodicSnapshot.activeEntries().isEmpty()) {
                    for (String verifiedKey : assessment.newlyVerifiedLinkKeys()) {
                        var outcome = episodicMemoryStore.recordVerification(userId, verifiedKey);
                        episodicSnapshot = outcome.snapshot();
                    }
                }
                matchedEpisodicEntry = findMatchingEpisodicEntry(episodicSnapshot, question, retrievedTriples);
            } catch (RuntimeException ignored) {
                // 跨会话情景记忆异常静默隔离，不阻塞主对话支架
            }
        }

        boolean explicitUnderstoodPhrase = EXPLICIT_UNDERSTOOD_PATTERN.matcher(question).find();
        boolean realSelfBridged = prevActive && !isStall && assessment.misconceptions().isEmpty()
                && (!assessment.newlyVerifiedLinkKeys().isEmpty() || assessment.explicitUnderstoodConfirmed());
        boolean isUnderstood = prevActive && (realSelfBridged || explicitUnderstoodPhrase
                || (!isStall && assessment.misconceptions().isEmpty() && assessment.understandingScore() >= 0.72));

        boolean highLoadAlert = signal != null && signal.recentHighLoadAlert();
        boolean highLoadOrWeak = signal != null && (
                signal.recentHighLoadAlert()
                        || signal.prerequisiteBlocked()
                        || ("FOUNDATION_WEAK".equalsIgnoreCase(signal.profileType())
                        && "RED".equalsIgnoreCase(signal.autonomyLevel()))
        );
        boolean greenFastFade = signal != null
                && "GREEN".equalsIgnoreCase(signal.autonomyLevel())
                && signal.focusConceptMastery() != null
                && signal.focusConceptMastery() >= 0.80
                && !automationBias
                && !guarded
                && !isSocraticGuidanceTurn
                && !isStall
                && !highLoadAlert
                && !"TARGETED_PROBE".equals(override);
        String matchedMisconception = findMatchingMisconceptionTag(signal, question, retrievedTriples);

        int effectiveStall = (prevActive && isStall) ? (prevStallCount + 1) : (isStall ? 1 : prevStallCount);
        boolean terseReplyDrop = prevActive && !isStall && !explicitUnderstoodPhrase && question.length() <= 8;
        double loadScore = round2(clamp(
                0.30 * Math.min(2, prevProbeTurns)
                        + 0.35 * Math.min(2, effectiveStall)
                        + (highLoadAlert ? 0.25 : 0.0)
                        + 0.20 * Math.min(2, userDirectSkipCount)
                        + (terseReplyDrop ? 0.15 : 0.0),
                0.0,
                1.0
        ));

        TargetMissingLink targetLink = assessment.targetMissingLink();
        MetacognitiveStage stage;
        PedagogicalMove move;
        boolean fadedThisTurn = false;
        boolean canBailout = false;
        boolean selfBridgedThisTurn = false;
        boolean budgetBailoutThisTurn = false;
        boolean userDirectSkipThisTurn = false;
        int nextStallCount = prevStallCount;
        int nextProbeTurns = prevProbeTurns;
        int nextTurnsInCycle = prevTurnsInCycle;
        int turnsInConvergedLoop = 0;
        String adaptationMode = "NONE";
        String summary;
        String extraTail = "";
        List<String> quickChips = List.of();

        // 优先级 1：显式请求直接解释（逃生阀或三臂实验 ALWAYS_DIRECT）
        if ("DIRECT_EXPLAIN".equals(override)) {
            if (guarded) {
                stage = MetacognitiveStage.ADJUSTING;
                move = PedagogicalMove.CONTRASTIVE_CHOICE_HINT;
                nextStallCount = Math.max(1, prevStallCount);
                nextProbeTurns = prevProbeTurns + 1;
                nextTurnsInCycle = prevTurnsInCycle + 1;
                summary = "客观题防盲从保护生效中：已展开核心考点原理与排查线索，仍保留自主选出答案环节。";
                extraTail = "\n[客观题防盲从底线] 请完整讲清本题涉及的图谱原理与选项排查依据，但严禁直接报出最终选项字母（A/B/C/D）。";
            } else if (prevActive) {
                stage = MetacognitiveStage.FADED;
                move = PedagogicalMove.BUDGET_BAILOUT_EXPLAIN;
                fadedThisTurn = true;
                budgetBailoutThisTurn = true;
                userDirectSkipThisTurn = true;
                userDirectSkipCount = userDirectSkipCount + 1;
                nextStallCount = 0;
                nextProbeTurns = 0;
                nextTurnsInCycle = prevTurnsInCycle + 1;
                completedCycles = completedCycles + 1;
                turnsInConvergedLoop = nextTurnsInCycle;
                summary = "已响应跳过追问指令，立即切换为完整结构化图谱解析并点明核心联系。";
                extraTail = buildBailoutExplainTail(targetLink);
            } else {
                stage = MetacognitiveStage.FADED;
                move = PedagogicalMove.DIRECT_EXPLAIN;
                nextStallCount = 0;
                nextProbeTurns = 0;
                nextTurnsInCycle = 1;
                summary = "已按直接精讲策略输出完整图谱循证解析。";
                extraTail = "\n[教学策略 · 直接结构化精讲] 请直接给出结构清晰、证据充分的完整解答与 `[序号]` 图谱引文，无需反问。";
            }
        } else if (prevActive && !guarded
                && (prevProbeTurns >= maxProbeTurns || effectiveStall >= 2 || loadScore >= 0.80)) {
            // 优先级 3：概念理解交互负荷预算硬熔断（满 2 轮追问或第 2 次卡壳强制直讲）
            stage = MetacognitiveStage.FADED;
            move = PedagogicalMove.BUDGET_BAILOUT_EXPLAIN;
            fadedThisTurn = true;
            budgetBailoutThisTurn = true;
            nextStallCount = 0;
            nextProbeTurns = 0;
            nextTurnsInCycle = prevTurnsInCycle + 1;
            completedCycles = completedCycles + 1;
            turnsInConvergedLoop = nextTurnsInCycle;
            summary = "已达追问交互负荷预算，已停止继续追问并切换为完整体系解析与遗漏联系梳理。";
            extraTail = buildBailoutExplainTail(targetLink);
        } else if (isUnderstood) {
            // 优先级 4a：活跃引导周期内达成理解消退
            stage = MetacognitiveStage.FADED;
            move = PedagogicalMove.DIRECT_EXPLAIN;
            fadedThisTurn = true;
            selfBridgedThisTurn = realSelfBridged;
            nextStallCount = 0;
            nextProbeTurns = 0;
            nextTurnsInCycle = prevTurnsInCycle + 1;
            completedCycles = completedCycles + 1;
            turnsInConvergedLoop = nextTurnsInCycle;
            summary = realSelfBridged
                    ? "已自主补齐核心图谱知识联系，支架已消退并切换为完整体系归纳。"
                    : "已结束追问引导，支架已消退并切换为完整体系归纳。";
        } else if (greenFastFade) {
            // 优先级 4b：绿区高掌握学习者防专业逆转快速消退
            stage = MetacognitiveStage.FADED;
            move = PedagogicalMove.DIRECT_EXPLAIN;
            fadedThisTurn = prevActive;
            nextStallCount = 0;
            nextProbeTurns = 0;
            nextTurnsInCycle = prevActive ? prevTurnsInCycle + 1 : 1;
            if (prevActive) {
                completedCycles = completedCycles + 1;
                turnsInConvergedLoop = nextTurnsInCycle;
            }
            adaptationMode = "EXPERTISE_FAST_FADE";
            summary = "检测到该核心概念掌握稳固，已快速消退基础支架并切换为高阶精炼总结。";
            extraTail = "\n[学情感知支架 · 高阶快退] 该概念在当前学习者规则掌握度较高，请跳过冗余初级铺垫，直接给出精炼原理对照、边界条件与 `[序号]` 图谱引文。";
        } else if ((prevActive && isStall) || !assessment.misconceptions().isEmpty()) {
            // 优先级 5：卡壳或当轮表达出现方向反转/极性冲突误解 -> 二选一线索辨析
            stage = MetacognitiveStage.ADJUSTING;
            move = PedagogicalMove.CONTRASTIVE_CHOICE_HINT;
            nextStallCount = isStall ? (prevStallCount + 1) : prevStallCount;
            nextProbeTurns = prevProbeTurns + 1;
            nextTurnsInCycle = prevActive ? prevTurnsInCycle + 1 : 1;
            canBailout = !guarded;
            quickChips = buildQuickReplyChips(move, targetLink);
            summary = !assessment.misconceptions().isEmpty()
                    ? "检测到概念关系方向或条件偏差，已给出图谱证据锚点与二选一辨析线索。"
                    : "检测到第 " + nextStallCount + " 次思路卡壳，已下调坡度并提供具体图谱线索与二选一引导。";
            extraTail = buildContrastiveHintTail(targetLink, assessment);
        } else if (!prevActive && !isSocraticGuidanceTurn && !automationBias && !"TARGETED_PROBE".equals(override)
                && highLoadOrWeak) {
            // 优先级 6a：薄弱生 / 先修受阻 / 近期高主观负荷 -> 垫脚石分段降载直讲 + 微确认（不封锁答案）
            stage = MetacognitiveStage.PLANNING;
            move = PedagogicalMove.FOUNDATION_EXPLAIN_THEN_CHECK;
            nextStallCount = 0;
            nextProbeTurns = 0;
            nextTurnsInCycle = 1;
            adaptationMode = "LOAD_REDUCED_CHUNKED";
            summary = "结合近期学情或较高主观负荷自评，已启用分段降载讲解与前置概念铺垫。";
            extraTail = "[学情感知支架 · 分段降载] 请正常解答学生问题，但需严格控制单段表达密度：每段不超过 3 个核心要点，先用 1 句生活/工程直觉铺垫前置概念再展开，避免一次性堆砌过多术语，并在关键结论旁标注 `[序号]` 图谱引文。";
        } else if (!prevActive && !isSocraticGuidanceTurn && !automationBias && !"TARGETED_PROBE".equals(override)
                && matchedMisconception != null) {
            // 优先级 6b：常规首轮静态命中历史易错标签 -> 正常直讲附加定向辨析（保持 LAS-SRL 零回归）
            stage = MetacognitiveStage.MONITORING;
            move = PedagogicalMove.DIRECT_EXPLAIN;
            nextStallCount = 0;
            nextProbeTurns = 0;
            nextTurnsInCycle = 1;
            adaptationMode = "MISCONCEPTION_TARGETED";
            summary = "检测到历史易混标签「" + matchedMisconception + "」，已附加定向概念辨析提醒。";
            extraTail = "[学情感知支架 · 错因定向辨析] 请结合当前课程图谱证据，额外用 1~2 句对比澄清该生近期易混点（「" + matchedMisconception + "」），仅做概念辨析而不提及或泄露任何题库答案。";
        } else if (shouldTriggerTargetedProbe(
                prevActive,
                isSocraticGuidanceTurn,
                automationBias,
                guarded,
                override,
                autoZpdEnabled,
                signal,
                assessment,
                loadScore,
                question
        )) {
            // 优先级 7：最近发展区（ZPD）或显式引导下的遗漏知识联系定点单问
            stage = prevActive ? MetacognitiveStage.MONITORING : MetacognitiveStage.PLANNING;
            move = PedagogicalMove.TARGETED_LINK_PROBE;
            nextStallCount = prevActive ? prevStallCount : 0;
            nextProbeTurns = prevProbeTurns + 1;
            nextTurnsInCycle = prevActive ? prevTurnsInCycle + 1 : 1;
            canBailout = !guarded;
            quickChips = buildQuickReplyChips(move, targetLink);
            if (prevActive) {
                summary = "正在核验当前推导思路与课程图谱证据的契合度，聚焦待补齐的关键知识联系。";
            } else if (automationBias) {
                summary = "识别到整题直接索要答案倾向，已启用最小帮助拆解引导，暂缓直出最终选项。";
            } else {
                summary = "识别到核心概念间尚有关键图谱联系待建立，已启用单跳定点追问（第 "
                        + nextProbeTurns + "/" + maxProbeTurns + " 轮预算）。";
            }
            extraTail = buildTargetedProbeTail(targetLink, nextProbeTurns, maxProbeTurns);
        } else if (prevActive) {
            // 活跃追问周期兜底收敛（无剩余缺口边或中度摩擦负荷上升）：显式收敛至 FADED 并清理 Redis 计数，杜绝悬空僵尸状态
            stage = MetacognitiveStage.FADED;
            boolean elevatedLoadBailout = loadScore >= 0.55 && targetLink != null;
            move = elevatedLoadBailout ? PedagogicalMove.BUDGET_BAILOUT_EXPLAIN : PedagogicalMove.DIRECT_EXPLAIN;
            fadedThisTurn = true;
            budgetBailoutThisTurn = elevatedLoadBailout;
            nextStallCount = 0;
            nextProbeTurns = 0;
            nextTurnsInCycle = prevTurnsInCycle + 1;
            completedCycles = completedCycles + 1;
            turnsInConvergedLoop = nextTurnsInCycle;
            summary = elevatedLoadBailout
                    ? "检测到交互摩擦负荷上升，已及时停止追问并切换为完整体系解析。"
                    : "当前核心知识联系已梳理完毕，支架已平稳消退并输出完整归纳。";
            extraTail = elevatedLoadBailout
                    ? buildBailoutExplainTail(targetLink)
                    : "\n[教学策略 · 直接结构化精讲] 请结合当前课程图谱证据给出结构清晰的完整归纳与 `[序号]` 引文，无需继续反问。";
        } else if (!isSocraticGuidanceTurn && !automationBias && !"TARGETED_PROBE".equals(override)
                && matchedEpisodicEntry != null) {
            stage = MetacognitiveStage.MONITORING;
            move = PedagogicalMove.DIRECT_EXPLAIN;
            nextStallCount = 0;
            nextProbeTurns = 0;
            nextTurnsInCycle = 1;
            adaptationMode = "EPISODIC_MEMORY_REMINDER";
            String relText = matchedEpisodicEntry.subject() + " -> "
                    + matchedEpisodicEntry.predicate() + " -> " + matchedEpisodicEntry.object();
            summary = "命中跨会话易混记忆（「" + relText + "」），已附加非剧透关系辨析提醒。";
            extraTail = buildEpisodicMemoryTail(matchedEpisodicEntry);
        } else {
            return ScaffoldDecision.none();
        }

        if (matchedEpisodicEntry != null && !"EPISODIC_MEMORY_REMINDER".equals(adaptationMode)) {
            extraTail = extraTail + "\n" + buildEpisodicMemoryTail(matchedEpisodicEntry);
            summary = summary + "（含跨会话易混记忆提醒）";
        }

        // 在已激活的 P/M/A 阶段叠加 LAS-SRL 学情感知适配说明
        if ("NONE".equals(adaptationMode) && stage.isActiveGuidance()) {
            if (highLoadOrWeak) {
                adaptationMode = "LOAD_REDUCED_CHUNKED";
                extraTail = extraTail + "\n[学情感知支架 · 分段降载] 单段不超过 3 个核心要点，先用 1 句直觉铺垫前置概念再展开，避免一次性堆砌术语。";
                summary = summary + "（已叠加分段降载提示）";
            } else if (matchedMisconception != null) {
                adaptationMode = "MISCONCEPTION_TARGETED";
                extraTail = extraTail + "\n[学情感知支架 · 错因定向辨析] 请重点对比澄清历史易混标签（「" + matchedMisconception + "」），引导学生自主分辨而不直报题库答案。";
                summary = summary + "（已叠加易错点「" + matchedMisconception + "」辨析）";
            }
        } else if ("LOAD_REDUCED_CHUNKED".equals(adaptationMode) && matchedMisconception != null) {
            extraTail = extraTail + "\n同时请重点辨析历史易混标签（「" + matchedMisconception + "」），不泄露题库答案。";
        }

        String primaryEntity = extractPrimaryEntity(retrievedTriples, topicSwitched ? null : rawPrev);
        List<String> mergedVerified = mergeVerifiedKeys(priorVerifiedKeys, assessment.verifiedLinkKeys());
        String pendingTargetKey = (canBailout && targetLink != null) ? targetLink.tripleKey() : null;
        boolean persistActiveGuidance = stage.isActiveGuidance() && canBailout || (guarded && stage != MetacognitiveStage.FADED);

        if (stateStore != null && userId != null && !userId.isBlank()
                && !"anonymous".equalsIgnoreCase(userId.trim())
                && sessionId != null && !sessionId.isBlank()) {
            MetacognitiveStage storedStage = (!persistActiveGuidance && stage == MetacognitiveStage.PLANNING
                    && move == PedagogicalMove.FOUNDATION_EXPLAIN_THEN_CHECK)
                    ? MetacognitiveStage.NONE
                    : (move == PedagogicalMove.DIRECT_EXPLAIN && stage == MetacognitiveStage.MONITORING && !canBailout && !guarded
                    ? MetacognitiveStage.NONE
                    : stage);
            stateStore.save(userId, sessionId, new ScaffoldSessionState(
                    storedStage.name(),
                    nextStallCount,
                    nextTurnsInCycle,
                    completedCycles,
                    guarded && stage != MetacognitiveStage.FADED,
                    primaryEntity,
                    Instant.ofEpochMilli(clock.millis()).toString(),
                    nextProbeTurns,
                    userDirectSkipCount,
                    pendingTargetKey,
                    mergedVerified,
                    move.name()
            ));
        }

        String baseTail = buildTailConstraint(stage, isSocraticGuidanceTurn, automationBias || guarded);
        String tailConstraint = (baseTail + (baseTail.isEmpty() || extraTail.startsWith("\n") ? "" : "\n") + extraTail).strip();
        String signalBasis = buildCombinedSignalBasis(signal, adaptationMode, assessment);
        String targetHint = (canBailout && targetLink != null) ? targetLink.nonSpoilerHint() : null;

        return ScaffoldDecision.ofEapd(
                stage,
                stage.label(),
                guarded,
                fadedThisTurn,
                nextStallCount,
                completedCycles,
                tailConstraint,
                summary,
                previousStage,
                adaptationMode,
                signalBasis,
                move,
                assessment.understandingScore(),
                loadScore,
                nextProbeTurns,
                maxProbeTurns,
                targetHint,
                canBailout ? quickChips : List.of(),
                canBailout,
                selfBridgedThisTurn,
                budgetBailoutThisTurn,
                userDirectSkipThisTurn,
                turnsInConvergedLoop
        );
    }

    private static boolean shouldTriggerTargetedProbe(
            boolean prevActive,
            boolean isSocraticGuidanceTurn,
            boolean automationBias,
            boolean guarded,
            String override,
            boolean autoZpdEnabled,
            LearnerScaffoldSignal signal,
            UnderstandingAssessmentResult assessment,
            double loadScore,
            String question
    ) {
        if (isSocraticGuidanceTurn || automationBias || guarded || "TARGETED_PROBE".equals(override)) {
            return true;
        }
        if (prevActive) {
            return assessment.targetMissingLink() != null && loadScore < 0.55;
        }
        if (!autoZpdEnabled || signal == null || assessment.targetMissingLink() == null || assessment.singleFactLookup()) {
            return false;
        }
        if (!RELATIONAL_INQUIRY_PATTERN.matcher(question).find()) {
            return false;
        }
        double u = assessment.understandingScore();
        return u >= 0.30 && u < 0.75 && loadScore < 0.55;
    }

    private static boolean isTopicSwitched(
            ScaffoldSessionState prev,
            String question,
            List<PythonTriple> triples,
            String override
    ) {
        if (prev == null || prev.lastEntity() == null || prev.lastEntity().isBlank()) {
            return false;
        }
        if ("DIRECT_EXPLAIN".equals(override) || triples == null || triples.isEmpty()) {
            return false;
        }
        String q = question == null ? "" : question.trim();
        if (prev.stageEnum().isActiveGuidance() && prev.automationBiasGuarded()
                && (DIRECT_ANSWER_REQUEST_PATTERN.matcher(q).find()
                || OBJECTIVE_FOLLOWUP_PATTERN.matcher(q).find()
                || q.length() <= 36)) {
            return false;
        }

        List<String> anchorEntities = new ArrayList<>(3);
        anchorEntities.add(prev.lastEntity().trim().toLowerCase(Locale.ROOT));
        if (prev.pendingTargetLinkKey() != null && !prev.pendingTargetLinkKey().isBlank()) {
            String[] parts = prev.pendingTargetLinkKey().split("\\|", -1);
            if (parts.length >= 1 && !parts[0].isBlank()) {
                anchorEntities.add(parts[0].trim().toLowerCase(Locale.ROOT));
            }
            if (parts.length >= 3 && !parts[2].isBlank()) {
                anchorEntities.add(parts[2].trim().toLowerCase(Locale.ROOT));
            }
        }
        String qLower = q.toLowerCase(Locale.ROOT);
        for (String anchor : anchorEntities) {
            if (!anchor.isEmpty() && qLower.contains(anchor)) {
                return false;
            }
        }
        int limit = Math.min(6, triples.size());
        for (int i = 0; i < limit; i++) {
            PythonTriple t = triples.get(i);
            if (t == null) {
                continue;
            }
            String s = t.subject() == null ? "" : t.subject().trim().toLowerCase(Locale.ROOT);
            String o = t.object() == null ? "" : t.object().trim().toLowerCase(Locale.ROOT);
            for (String anchor : anchorEntities) {
                if ((!s.isEmpty() && (s.contains(anchor) || anchor.contains(s)))
                        || (!o.isEmpty() && (o.contains(anchor) || anchor.contains(o)))) {
                    return false;
                }
            }
        }
        return true;
    }

    public static List<EvidenceTripleInput> toEvidenceTripleInputs(List<PythonTriple> triples) {
        if (triples == null || triples.isEmpty()) {
            return List.of();
        }
        List<EvidenceTripleInput> list = new ArrayList<>(Math.min(8, triples.size()));
        for (int i = 0; i < Math.min(8, triples.size()); i++) {
            PythonTriple t = triples.get(i);
            if (t == null) {
                continue;
            }
            String quote = (t.provenance() != null && t.provenance().evidenceQuote() != null)
                    ? t.provenance().evidenceQuote()
                    : "";
            List<QualifierInput> quals = List.of();
            if (t.provenance() != null && t.provenance().qualifiers() != null) {
                quals = t.provenance().qualifiers().stream()
                        .filter(q -> q != null && q.text() != null && !q.text().isBlank())
                        .map(q -> new QualifierInput(q.kind(), q.text()))
                        .toList();
            }
            list.add(new EvidenceTripleInput(i + 1, t.subject(), t.predicate(), t.object(), quote, quals));
        }
        return List.copyOf(list);
    }

    private static String buildEpisodicMemoryTail(EpisodicMisconceptionEntry entry) {
        String rel = entry.subject() + " -> " + entry.predicate() + " -> " + entry.object();
        return "[跨会话易混记忆提醒] 该生过往曾对关系「" + rel + "」存在混淆（巩固进度 "
                + entry.verifiedCount() + "/" + entry.targetVerifyCount()
                + "），请在解答关联概念时用 1 句自然点明该关系的准确方向与适用条件，严禁泄露任何题库选项答案。";
    }

    private static EpisodicMisconceptionEntry findMatchingEpisodicEntry(
            EpisodicMemorySnapshot snapshot,
            String question,
            List<PythonTriple> triples
    ) {
        if (snapshot == null || snapshot.activeEntries().isEmpty()) {
            return null;
        }
        String qLower = question == null ? "" : question.trim().toLowerCase(Locale.ROOT);
        for (EpisodicMisconceptionEntry entry : snapshot.activeEntries()) {
            if (entry == null) {
                continue;
            }
            String s = entry.subject() == null ? "" : entry.subject().trim().toLowerCase(Locale.ROOT);
            String o = entry.object() == null ? "" : entry.object().trim().toLowerCase(Locale.ROOT);
            if ((s.length() >= 2 && qLower.contains(s)) || (o.length() >= 2 && qLower.contains(o))) {
                return entry;
            }
            if (triples != null) {
                int limit = Math.min(6, triples.size());
                for (int i = 0; i < limit; i++) {
                    PythonTriple t = triples.get(i);
                    if (t == null) {
                        continue;
                    }
                    String ts = t.subject() == null ? "" : t.subject().trim().toLowerCase(Locale.ROOT);
                    String to = t.object() == null ? "" : t.object().trim().toLowerCase(Locale.ROOT);
                    if ((!s.isEmpty() && (s.equals(ts) || s.equals(to)))
                            || (!o.isEmpty() && (o.equals(ts) || o.equals(to)))) {
                        return entry;
                    }
                }
            }
        }
        return null;
    }

    private static String buildTargetedProbeTail(TargetMissingLink target, int probeTurn, int maxProbeTurns) {
        if (target == null) {
            return "[教学策略 · 单跳追问] 请先用 1 句话肯定学生思考切入点，再仅提出 1 个聚焦核心概念关系的启发问题（严禁连问多个问题，控制在 240 字内）。";
        }
        return "[教学策略 · 遗漏联系定点单问（第 " + probeTurn + "/" + maxProbeTurns + " 轮）] "
                + "请先用 1 句话肯定学生已提及的概念基础，随后严格聚焦图谱桥接关系 [" + target.tripleIndex() + "]（围绕「"
                + target.subject() + "」是如何通过“" + target.predicate() + "”关联到「" + target.object()
                + "」的机制，暂不直接替学生说出最终结论句），**仅提出唯一 1 个单跳启发问题**（全文不超过 240 字，严禁连环多问，禁止输出代码块）。";
    }

    private static String buildContrastiveHintTail(TargetMissingLink target, UnderstandingAssessmentResult assessment) {
        StringBuilder sb = new StringBuilder("[教学策略 · 二选一线索辨析] ");
        if (!assessment.misconceptions().isEmpty()) {
            sb.append("检测到概念关系偏差（").append(assessment.misconceptions().getFirst().summary()).append("）。");
        }
        if (target != null) {
            sb.append("请直接引用关键图谱证据 [").append(target.tripleIndex()).append("] 作为跳板，围绕「")
                    .append(target.subject()).append("」给出低门槛的**二选一判断线索**，降低推理负荷（控制在 250 字内，仅保留 1 个二选一问号）。");
        } else {
            sb.append("请直接给出 1 条核心图谱证据 `[序号]` 并提供二选一判断线索（控制在 250 字内）。");
        }
        return sb.toString();
    }

    private static String buildBailoutExplainTail(TargetMissingLink target) {
        StringBuilder sb = new StringBuilder(
                "[教学策略 · 交互负荷预算熔断直讲] 已停止继续追问！请解除字数与禁答限制，先温和肯定学生的探索，随后直接给出结构清晰、证据充分的完整解答与 `[序号]` 图谱引文");
        if (target != null) {
            sb.append("，并用单独加粗要点重点讲清此前待串联的关键图谱联系（「")
                    .append(target.subject()).append(" — ").append(target.predicate())
                    .append(" — ").append(target.object()).append("」）");
        }
        sb.append("，末尾不再追加反问。");
        return sb.toString();
    }

    private static List<String> buildQuickReplyChips(PedagogicalMove move, TargetMissingLink target) {
        List<String> chips = new ArrayList<>(2);
        if (target != null && !target.subject().isBlank()) {
            chips.add("我认为「" + target.subject() + "」在这层联系中的作用是：");
        } else {
            chips.add("我目前的推导思路是：");
        }
        if (move == PedagogicalMove.TARGETED_LINK_PROBE) {
            chips.add("还不太确定，请给一条二选一图谱线索");
        }
        return List.copyOf(chips);
    }

    private static List<String> mergeVerifiedKeys(Set<String> prior, List<String> current) {
        Set<String> merged = new LinkedHashSet<>();
        if (prior != null) {
            merged.addAll(prior);
        }
        if (current != null) {
            merged.addAll(current);
        }
        if (merged.size() <= MAX_VERIFIED_HISTORY) {
            return List.copyOf(merged);
        }
        return List.copyOf(merged).subList(merged.size() - MAX_VERIFIED_HISTORY, merged.size());
    }

    private static String buildCombinedSignalBasis(
            LearnerScaffoldSignal signal,
            String adaptationMode,
            UnderstandingAssessmentResult assessment
    ) {
        if (signal != null && signal.signalBasis() != null && !signal.signalBasis().isBlank()
                && !"NONE".equals(adaptationMode)) {
            return truncateBasis(signal.signalBasis(), 160);
        }
        if (assessment != null && !assessment.evidenceBasisSummary().isBlank()) {
            return truncateBasis(assessment.evidenceBasisSummary(), 160);
        }
        return "";
    }

    private static String findMatchingMisconceptionTag(
            LearnerScaffoldSignal signal,
            String question,
            List<PythonTriple> triples
    ) {
        if (signal == null || signal.recentMisconceptionTags().isEmpty()) {
            return null;
        }
        StringBuilder corpus = new StringBuilder(question == null ? "" : question.toLowerCase(Locale.ROOT));
        if (triples != null) {
            for (int i = 0; i < Math.min(4, triples.size()); i++) {
                PythonTriple t = triples.get(i);
                if (t != null) {
                    if (t.subject() != null) corpus.append(' ').append(t.subject().toLowerCase(Locale.ROOT));
                    if (t.object() != null) corpus.append(' ').append(t.object().toLowerCase(Locale.ROOT));
                }
            }
        }
        String normCorpus = corpus.toString();
        for (String tag : signal.recentMisconceptionTags()) {
            if (tag == null || tag.isBlank()) {
                continue;
            }
            String clean = tag.trim().toLowerCase(Locale.ROOT);
            if (normCorpus.contains(clean)) {
                return tag.trim();
            }
            String compact = clean.replaceAll("[\\s\\p{Punct}，。！？、与和或的混淆误解错误]+", "");
            for (int i = 0; i <= compact.length() - 2; i++) {
                String bigram = compact.substring(i, i + 2);
                if (normCorpus.contains(bigram)) {
                    return tag.trim();
                }
            }
        }
        return null;
    }

    private static String truncateBasis(String basis, int maxLen) {
        String clean = basis.strip();
        return clean.length() <= maxLen ? clean : clean.substring(0, maxLen) + "...";
    }

    static boolean detectAutomationBias(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        int optionMatches = 0;
        Matcher m = OPTION_MARKER_PATTERN.matcher(question);
        while (m.find()) {
            optionMatches++;
            if (optionMatches >= 2) {
                break;
            }
        }
        boolean hasObjectiveFormat = optionMatches >= 2 || BLANK_MARKER_PATTERN.matcher(question).find();
        if (!hasObjectiveFormat) {
            return false;
        }
        boolean asksDirectAnswer = DIRECT_ANSWER_REQUEST_PATTERN.matcher(question).find();
        return asksDirectAnswer || question.length() >= 40;
    }

    static boolean detectStallSignal(String question, boolean prevActive) {
        if (question == null || question.isBlank()) {
            return false;
        }
        if (STALL_SIGNAL_PATTERN.matcher(question).find()) {
            return true;
        }
        return prevActive && question.length() <= 12
                && (question.contains("?") || question.contains("？") || question.contains("猜"));
    }

    private static String extractPrimaryEntity(List<PythonTriple> triples, ScaffoldSessionState prev) {
        if (triples != null && !triples.isEmpty() && triples.getFirst() != null
                && triples.getFirst().subject() != null && !triples.getFirst().subject().isBlank()) {
            return triples.getFirst().subject().trim();
        }
        return prev == null ? "" : (prev.lastEntity() == null ? "" : prev.lastEntity());
    }

    private static String buildTailConstraint(
            MetacognitiveStage stage,
            boolean isSocraticGuidanceTurn,
            boolean automationBias
    ) {
        if (stage == MetacognitiveStage.FADED) {
            return "[元认知支架 · 已理解消退] 学生已展现核心理解，请解除苏格拉底字数与禁答限制，直接给出结构清晰的完整归纳、易错边界提醒与 `[序号]` 图谱引文。";
        }
        if (isSocraticGuidanceTurn) {
            String phaseBody = switch (stage) {
                case PLANNING -> "当前处于元认知「任务拆解(P)」阶段：先帮学生定位核心图谱考点与分析切入点，暂不直接给出最终标准答案或选项字母；控制在 250 字内，禁止输出工作区代码块，以 1 个启发式问题结尾。";
                case MONITORING -> "当前处于元认知「过程监控(M)」阶段：先对照图谱证据肯定学生正确部分、温和指出偏差，暂不直接抛出完整终答；控制在 250 字内，禁止输出工作区代码块，以 1 个针对性自检反问结尾。";
                case ADJUSTING -> "当前处于元认知「降负荷线索(A)」阶段：学生当前卡壳，请直接引用 1~2 条关键图谱证据 `[序号]` 作为具体跳板，并给出低门槛的二选一思考线索；控制在 260 字内，禁止输出完整终答或工作区代码块。";
                default -> "";
            };
            return "[本轮回复硬约束 · 苏格拉底引导]\n" + phaseBody;
        }
        if (automationBias) {
            return switch (stage) {
                case PLANNING -> "[本轮回复约束 · 最小帮助元认知引导(P)] 检测到学生直接贴出题目或索要答案。请遵循最小帮助原则：先拆解本题考察的课程图谱概念与选项排查维度，暂不直接报出最终选项字母，引导学生在下一轮说出判断依据。";
                case MONITORING -> "[本轮回复约束 · 最小帮助元认知引导(M)] 请对照图谱证据反馈学生当前推理的正误方向，暂不直接报出最终答案字母，并给出 1 个关键自检提问。";
                case ADJUSTING -> "[本轮回复约束 · 最小帮助元认知引导(A)] 学生当前卡壳，请给出 1~2 条最直接的图谱证据 `[序号]` 作为排除线索，缩小至二选一范围，不直接报出最终选项字母，引导其自主选出答案。";
                default -> "";
            };
        }
        return "";
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
