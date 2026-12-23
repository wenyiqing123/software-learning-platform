package edu.wfust.learning.ai.agent.scaffold;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldSessionState;
import edu.wfust.learning.ai.client.PythonTriple;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 确定性自适应元认知支架策略引擎（AMS：Planning -> Monitoring -> Adjusting -> Fading）：
 * - 零额外模型调用、毫秒级响应；
 * - 严格豁免 DOC_AUTHORING / LOCAL_FILE_INSPECT / STUDY_ACTION_HITL / Plan-and-Execute 与 /feynman；
 * - 在概念问答中按最小帮助原则拦截整题索要答案（防自动化偏见），并在学生展示实质理解后消退支架。
 */
@Component
public class AdaptiveMetacognitiveScaffoldPolicy {
    private static final Pattern OPTION_MARKER_PATTERN = Pattern.compile("(?m)(?:^|[\\s\\n])[A-D][\\.、．\\)）]");
    private static final Pattern BLANK_MARKER_PATTERN = Pattern.compile("（\\s*）|\\(\\s*\\)|_{3,}");
    private static final Pattern DIRECT_ANSWER_REQUEST_PATTERN =
            Pattern.compile("直接给答案|直接告诉我答案|选哪个|选什么|答案是什么|帮我选|帮我做这道题|标准答案");
    private static final Pattern STALL_SIGNAL_PATTERN =
            Pattern.compile("不会|不懂|不明白|卡住|不知道怎么想|太难|给点提示|提示一下|没思路|还是不会");
    private static final Pattern EXPLICIT_UNDERSTOOD_PATTERN =
            Pattern.compile("我已理解|我懂了|明白了.*总结|请给出完整总结|总结一下");

    private final AclSafeRedisScaffoldStateStore stateStore;
    private final Clock clock;

    @Autowired
    public AdaptiveMetacognitiveScaffoldPolicy(AclSafeRedisScaffoldStateStore stateStore) {
        this(stateStore, Clock.systemUTC());
    }

    AdaptiveMetacognitiveScaffoldPolicy(AclSafeRedisScaffoldStateStore stateStore, Clock clock) {
        this.stateStore = stateStore;
        this.clock = clock == null ? Clock.systemUTC() : clock;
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
        return evaluate(request, userId, sessionId, route, hasExecutionPlan, isSocraticGuidanceTurn, retrievedTriples, null);
    }

    /**
     * 双通道学情感知自适应元认知支架（LAS-SRL）决策：
     * 结合对话态 AMS 状态机与来自 learning-service 的脱敏学情/近期主观负荷信号，
     * 执行薄弱生降载分段、错因定向辨析、绿区高掌握防专业逆转快速消退与工具/写改严格豁免。
     */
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
        // 规则 4：严格豁免写/改/Plan/HITL/localFiles 与非苏格拉底 /feynman
        if (request == null || hasExecutionPlan) {
            return ScaffoldDecision.none();
        }
        if (request.hasLocalFiles()) {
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
        ScaffoldSessionState prev = (stateStore == null)
                ? null
                : stateStore.load(userId, sessionId).orElse(null);

        MetacognitiveStage previousStage = prev == null ? MetacognitiveStage.NONE : prev.stageEnum();
        boolean prevActive = prev != null && previousStage.isActiveGuidance();
        boolean automationBias = detectAutomationBias(question);
        boolean isStall = detectStallSignal(question, prevActive);
        boolean isUnderstood = prevActive && detectUnderstandingSignal(question, isStall, retrievedTriples);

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
                && !isSocraticGuidanceTurn
                && !isStall
                && !signal.recentHighLoadAlert();
        String matchedMisconception = findMatchingMisconceptionTag(signal, question, retrievedTriples);

        MetacognitiveStage stage;
        boolean fadedThisTurn = false;
        int stallCount = prev == null ? 0 : Math.max(0, prev.stallCount());
        int turnsInCycle = prev == null ? 0 : Math.max(0, prev.turnsInCycle());
        int completedCycles = prev == null ? 0 : Math.max(0, prev.completedCycles());
        boolean guarded = automationBias || (prevActive && prev.automationBiasGuarded());
        String adaptationMode = "NONE";
        String summary;
        String extraTail = "";

        if (isUnderstood) {
            stage = MetacognitiveStage.FADED;
            fadedThisTurn = true;
            stallCount = 0;
            turnsInCycle = turnsInCycle + 1;
            completedCycles = completedCycles + 1;
            summary = "已展现核心机制理解，支架已消退并切换为完整体系归纳。";
        } else if (greenFastFade) {
            // 规则 3：绿区高掌握学习者防专业逆转快速消退
            stage = MetacognitiveStage.FADED;
            fadedThisTurn = prevActive;
            stallCount = 0;
            turnsInCycle = prevActive ? turnsInCycle + 1 : 1;
            if (prevActive) {
                completedCycles = completedCycles + 1;
            }
            adaptationMode = "EXPERTISE_FAST_FADE";
            summary = "检测到该核心概念掌握稳固，已快速消退基础支架并切换为高阶精炼总结。";
            extraTail = "\n[学情感知支架 · 高阶快退] 该概念在当前学习者规则掌握度较高，请跳过冗余初级铺垫，直接给出精炼原理对照、边界条件与 `[序号]` 图谱引文。";
        } else if (prevActive && isStall) {
            stage = MetacognitiveStage.ADJUSTING;
            stallCount = stallCount + 1;
            turnsInCycle = turnsInCycle + 1;
            summary = "检测到第 " + stallCount + " 次思路卡壳，已下调坡度并提供具体图谱线索与二选一引导。";
        } else if (prevActive && (isSocraticGuidanceTurn || automationBias || prev.automationBiasGuarded())) {
            stage = MetacognitiveStage.MONITORING;
            turnsInCycle = turnsInCycle + 1;
            summary = "正在核验当前推导思路与课程图谱证据的契合度，引导学生自主自检。";
        } else if (isSocraticGuidanceTurn || automationBias) {
            stage = MetacognitiveStage.PLANNING;
            stallCount = 0;
            turnsInCycle = 1;
            summary = automationBias
                    ? "识别到整题直接索要答案倾向，已启用最小帮助拆解引导，暂缓直出最终选项。"
                    : "已开启任务拆解引导，先定位考察核心概念与分析切入点。";
        } else if (highLoadOrWeak) {
            // 规则 1：薄弱生 / 先修受阻 / 近期高主观负荷 -> 常规概念问答激活降载分段（不拒答）
            stage = MetacognitiveStage.PLANNING;
            stallCount = 0;
            turnsInCycle = 1;
            adaptationMode = "LOAD_REDUCED_CHUNKED";
            summary = "结合近期学情或较高主观负荷自评，已启用分段降载讲解与前置概念铺垫。";
            extraTail = "[学情感知支架 · 分段降载] 请正常解答学生问题，但需严格控制单段表达密度：每段不超过 3 个核心要点，先用 1 句生活/工程直觉铺垫前置概念再展开，避免一次性堆砌过多术语，并在关键结论旁标注 `[序号]` 图谱引文。";
        } else if (matchedMisconception != null) {
            // 规则 2：历史易错标签命中当前概念 -> 启用定向辨析提示（绝不泄露题库答案）
            stage = MetacognitiveStage.MONITORING;
            stallCount = 0;
            turnsInCycle = 1;
            adaptationMode = "MISCONCEPTION_TARGETED";
            summary = "检测到历史易混标签「" + matchedMisconception + "」，已附加定向概念辨析提醒。";
            extraTail = "[学情感知支架 · 错因定向辨析] 请结合当前课程图谱证据，额外用 1~2 句对比澄清该生近期易混点（「" + matchedMisconception + "」），仅做概念辨析而不提及或泄露任何题库答案。";
        } else {
            return ScaffoldDecision.none();
        }

        // 在已激活的 P/M/A 阶段叠加规则 1 / 规则 2 的学情感知适配说明
        if ("NONE".equals(adaptationMode) && stage.isActiveGuidance()) {
            if (highLoadOrWeak) {
                adaptationMode = "LOAD_REDUCED_CHUNKED";
                extraTail = "\n[学情感知支架 · 分段降载] 单段不超过 3 个核心要点，先用 1 句直觉铺垫前置概念再展开，避免一次性堆砌术语。";
                summary = summary + "（已叠加分段降载提示）";
            } else if (matchedMisconception != null) {
                adaptationMode = "MISCONCEPTION_TARGETED";
                extraTail = "\n[学情感知支架 · 错因定向辨析] 请重点对比澄清历史易混标签（「" + matchedMisconception + "」），引导学生自主分辨而不直报题库答案。";
                summary = summary + "（已叠加易错点「" + matchedMisconception + "」辨析）";
            }
        } else if ("LOAD_REDUCED_CHUNKED".equals(adaptationMode) && matchedMisconception != null) {
            extraTail = extraTail + "\n同时请重点辨析历史易混标签（「" + matchedMisconception + "」），不泄露题库答案。";
        }

        String primaryEntity = extractPrimaryEntity(retrievedTriples, prev);
        if (stateStore != null && userId != null && !userId.isBlank()
                && !"anonymous".equalsIgnoreCase(userId.trim())
                && sessionId != null && !sessionId.isBlank()) {
            stateStore.save(userId, sessionId, new ScaffoldSessionState(
                    stage.name(),
                    stallCount,
                    turnsInCycle,
                    completedCycles,
                    guarded && stage != MetacognitiveStage.FADED,
                    primaryEntity,
                    Instant.ofEpochMilli(clock.millis()).toString()
            ));
        }

        String baseTail = buildTailConstraint(stage, isSocraticGuidanceTurn, automationBias);
        String tailConstraint = (baseTail + extraTail).strip();
        String signalBasis = (signal == null || signal.signalBasis() == null || "NONE".equals(adaptationMode))
                ? ""
                : truncateBasis(signal.signalBasis(), 160);
        return new ScaffoldDecision(
                stage,
                stage.label(),
                guarded,
                fadedThisTurn,
                stallCount,
                completedCycles,
                tailConstraint,
                summary,
                previousStage,
                adaptationMode,
                signalBasis
        );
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

    static boolean detectUnderstandingSignal(
            String question,
            boolean isStall,
            List<PythonTriple> retrievedTriples
    ) {
        if (question == null || question.isBlank()) {
            return false;
        }
        if (EXPLICIT_UNDERSTOOD_PATTERN.matcher(question).find()) {
            return true;
        }
        if (isStall || question.length() < 18 || retrievedTriples == null || retrievedTriples.isEmpty()) {
            return false;
        }
        String normQ = question.toLowerCase(Locale.ROOT);
        for (PythonTriple triple : retrievedTriples) {
            if (triple == null) {
                continue;
            }
            if (containsConceptTerm(normQ, triple.subject()) || containsConceptTerm(normQ, triple.object())) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsConceptTerm(String normalizedQuestion, String term) {
        if (term == null || term.isBlank()) {
            return false;
        }
        String clean = term.trim().toLowerCase(Locale.ROOT);
        if (clean.length() < 2) {
            return false;
        }
        if (normalizedQuestion.contains(clean)) {
            return true;
        }
        if (clean.length() > 6) {
            return normalizedQuestion.contains(clean.substring(0, 4));
        }
        return false;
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
                case PLANNING -> "当前处于元认知「任务拆解(P)」阶段：先帮学生定位核心图谱考点与分析切入点，暂不直接给出最终标准答案或选项字母；控制在 250 字内，禁止输出工作区代码块，以 1~2 个启发式问题结尾。";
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
                case ADJUSTING -> "[本轮回复约束 · 最小帮助元认知引导(A)] 学生当前卡壳，请给出 1~2 条最直接的图谱证据 `[序号]` 作为排除线索，缩小至二选一范围，引导其自主选出答案。";
                default -> "";
            };
        }
        return "";
    }
}
