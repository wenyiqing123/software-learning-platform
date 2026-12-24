package edu.wfust.learning.ai.agent.scaffold;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.RouteSource;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.MetacognitiveScaffoldView;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.PedagogicalMove;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class PedagogicalMovePolicyTest {

    private static IntentRouteDecision route(TutorIntent intent) {
        return new IntentRouteDecision(
                intent, RouteSource.RULE, 1.0, "test",
                intent.defaultToolGroups(), TutorIntent.expandTools(intent.defaultToolGroups()),
                Set.of(), 0, 10, false, false, false, false
        );
    }

    private static List<PythonTriple> twoPhaseLockTriples() {
        return List.of(
                new PythonTriple("两阶段锁", "通过划分加锁阶段与解锁阶段保证", "冲突可串行化", 0.95),
                new PythonTriple("两阶段锁", "在循环等待锁资源时可能导致", "死锁", 0.88)
        );
    }

    private static AnswerRequest askWithOverride(String question, String override) {
        return new AnswerRequest(
                question, QaMode.RANKED, List.of(), List.of(), List.of(),
                List.of(), "sess-eapd", false, null, List.of(), override
        );
    }

    @Test
    void routesZpdLearnerWithMissingBridgeLinkToTargetedSingleQuestionProbe() {
        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-24T01:00:00Z"), ZoneOffset.UTC);
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, fixed);

        LearnerScaffoldSignal yellowSignal = new LearnerScaffoldSignal(
                "APPLICATION_GAP", "应用迁移不足型", "YELLOW", "两阶段锁", 0.52, false,
                List.of(), false, "BALANCED", "基于个人规则掌握度(52%)"
        );

        ScaffoldDecision d1 = policy.evaluate(
                new AnswerRequest("为什么两阶段锁能实现事务隔离保证，它背后的核心机制是什么？", QaMode.RANKED),
                "u-zpd", "s-zpd", route(TutorIntent.CONCEPT_QA), false, false,
                twoPhaseLockTriples(), yellowSignal
        );

        assertThat(d1.pedagogicalMove()).isEqualTo(PedagogicalMove.TARGETED_LINK_PROBE);
        assertThat(d1.probeTurnCount()).isEqualTo(1);
        assertThat(d1.canBailoutToExplain()).isTrue();
        assertThat(d1.quickReplyChips()).isNotEmpty().hasSizeLessThanOrEqualTo(3);
        assertThat(d1.targetLinkHint())
                .contains("两阶段锁")
                .doesNotContain("冲突可串行化");

        MetacognitiveScaffoldView view = d1.toView();
        assertThat(view).isNotNull();
        assertThat(view.pedagogicalMove()).isEqualTo("TARGETED_LINK_PROBE");
        assertThat(view.pedagogicalMoveLabel()).isEqualTo("遗漏联系定点追问");
        assertThat(view.maxProbeTurns()).isEqualTo(2);
    }

    @Test
    void enforcesTwoTurnBudgetBailoutForConceptProbing() {
        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-24T01:00:00Z"), ZoneOffset.UTC);
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, fixed);

        // Turn 1: 苏格拉底概念追问 (probeTurnCount = 1)
        ScaffoldDecision d1 = policy.evaluate(
                new AnswerRequest("为什么两阶段锁能保证可串行化？", QaMode.RANKED),
                "u-bail", "s-bail", route(TutorIntent.CONCEPT_QA), false, true, twoPhaseLockTriples()
        );
        assertThat(d1.pedagogicalMove()).isEqualTo(PedagogicalMove.TARGETED_LINK_PROBE);
        assertThat(d1.probeTurnCount()).isEqualTo(1);

        // Turn 2: 仍仅提及孤立词，未补齐关系 (probeTurnCount = 2)
        ScaffoldDecision d2 = policy.evaluate(
                new AnswerRequest("可能跟事务给数据加锁有关，但我说不清阶段要求", QaMode.RANKED),
                "u-bail", "s-bail", route(TutorIntent.CONCEPT_QA), false, true, twoPhaseLockTriples()
        );
        assertThat(d2.probeTurnCount()).isEqualTo(2);
        assertThat(d2.stage().isActiveGuidance()).isTrue();

        // Turn 3: 已满 2 轮追问预算，仍未达成理解 -> 强制熔断直讲 (BUDGET_BAILOUT_EXPLAIN -> FADED)
        ScaffoldDecision d3 = policy.evaluate(
                new AnswerRequest("还是想不到具体怎么划分阶段，请帮我讲一下", QaMode.RANKED),
                "u-bail", "s-bail", route(TutorIntent.CONCEPT_QA), false, true, twoPhaseLockTriples()
        );
        assertThat(d3.pedagogicalMove()).isEqualTo(PedagogicalMove.BUDGET_BAILOUT_EXPLAIN);
        assertThat(d3.stage()).isEqualTo(MetacognitiveStage.FADED);
        assertThat(d3.canBailoutToExplain()).isFalse();
        assertThat(d3.probeTurnCount()).isZero();
        assertThat(d3.tailPromptConstraint()).contains("停止继续追问");
    }

    @Test
    void preservesObjectiveQuestionAntiCheatWithoutLeakingOptionOnBailout() {
        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-24T01:00:00Z"), ZoneOffset.UTC);
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, fixed);

        ScaffoldDecision d1 = policy.evaluate(
                new AnswerRequest("下列哪项正确？\nA. 白盒不看代码\nB. 两阶段锁保证冲突可串行化\nC. 都不对\nD. 以上皆是\n直接给答案", QaMode.RANKED),
                "u-obj", "s-obj", route(TutorIntent.CONCEPT_QA), false, false, twoPhaseLockTriples()
        );
        assertThat(d1.automationBiasGuarded()).isTrue();

        // 客观题索答下即使学生点击「直接看解释」覆盖，也不得解除选项禁报护栏
        ScaffoldDecision d2 = policy.evaluate(
                askWithOverride("跳过追问直接讲", "DIRECT_EXPLAIN"),
                "u-obj", "s-obj", route(TutorIntent.CONCEPT_QA), false, false, twoPhaseLockTriples()
        );
        assertThat(d2.automationBiasGuarded()).isTrue();
        assertThat(d2.tailPromptConstraint()).contains("不直接报出最终选项字母");
    }

    @Test
    void resetsProbeAndStallCountersOnMidSessionTopicSwitchWhileKeepingUserSkipPreference() {
        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-24T01:00:00Z"), ZoneOffset.UTC);
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, fixed);

        LearnerScaffoldSignal yellowLock = new LearnerScaffoldSignal(
                "APPLICATION_GAP", "应用迁移不足型", "YELLOW", "两阶段锁", 0.50, false,
                List.of(), false, "BALANCED", "掌握度50%"
        );

        // 先对“两阶段锁”触发 1 轮追问并主动跳过一次
        ScaffoldDecision d1 = policy.evaluate(
                new AnswerRequest("为什么两阶段锁能保证并发正确性？", QaMode.RANKED),
                "u-switch", "s-switch", route(TutorIntent.CONCEPT_QA), false, false,
                twoPhaseLockTriples(), yellowLock
        );
        assertThat(d1.probeTurnCount()).isEqualTo(1);

        ScaffoldDecision skip = policy.evaluate(
                askWithOverride("直接看完整解释", "DIRECT_EXPLAIN"),
                "u-switch", "s-switch", route(TutorIntent.CONCEPT_QA), false, false,
                twoPhaseLockTriples(), yellowLock
        );
        assertThat(skip.pedagogicalMove()).isEqualTo(PedagogicalMove.BUDGET_BAILOUT_EXPLAIN);

        // 同会话切换到全新主题“红黑树”，苏格拉底开启时 probeTurnCount 从 1 重新计数，不被旧题污染，且保留 skip 摩擦度
        List<PythonTriple> rbtTriples = List.of(
                new PythonTriple("红黑树", "通过黑高平衡约束保证", "查找时间复杂度O(log n)", 0.93)
        );
        ScaffoldDecision newTopic = policy.evaluate(
                new AnswerRequest("红黑树为什么能保证查找复杂度稳定？", QaMode.RANKED),
                "u-switch", "s-switch", route(TutorIntent.CONCEPT_QA), false, true, rbtTriples
        );
        assertThat(newTopic.probeTurnCount()).isEqualTo(1);
        assertThat(newTopic.stallCount()).isZero();
        assertThat(newTopic.interactionLoadScore()).isGreaterThanOrEqualTo(0.20);
    }

    @Test
    void userDirectExplainOverrideRaisesSessionFrictionAndSuppressesBorderlineAutoProbing() {
        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-24T01:00:00Z"), ZoneOffset.UTC);
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, fixed);

        LearnerScaffoldSignal yellowSignal = new LearnerScaffoldSignal(
                "APPLICATION_GAP", "应用迁移不足型", "YELLOW", "两阶段锁", 0.50, false,
                List.of(), false, "BALANCED", "掌握度50%"
        );

        // 连续两次追问被学生主动跳过 -> userDirectSkipCount = 2 -> L >= 0.40 + 额外负荷，抑制后续无开关自动追问
        policy.evaluate(new AnswerRequest("两阶段锁为什么能保证隔离？", QaMode.RANKED),
                "u-fric", "s-fric", route(TutorIntent.CONCEPT_QA), false, false, twoPhaseLockTriples(), yellowSignal);
        policy.evaluate(askWithOverride("直接解释", "DIRECT_EXPLAIN"),
                "u-fric", "s-fric", route(TutorIntent.CONCEPT_QA), false, false, twoPhaseLockTriples(), yellowSignal);

        policy.evaluate(askWithOverride("考考我死锁联系", "TARGETED_PROBE"),
                "u-fric", "s-fric", route(TutorIntent.CONCEPT_QA), false, false, twoPhaseLockTriples(), yellowSignal);
        policy.evaluate(askWithOverride("还是直接解释", "DIRECT_EXPLAIN"),
                "u-fric", "s-fric", route(TutorIntent.CONCEPT_QA), false, false, twoPhaseLockTriples(), yellowSignal);

        LearnerScaffoldSignal mildLoadYellow = new LearnerScaffoldSignal(
                "APPLICATION_GAP", "应用迁移不足型", "YELLOW", "红黑树", 0.50, false,
                List.of(), true, "BALANCED", "掌握度50%且近期负荷偏高"
        );
        List<PythonTriple> rbtTriples = List.of(
                new PythonTriple("红黑树", "通过旋转与变色维持", "近似平衡", 0.91),
                new PythonTriple("红黑树", "树高不超过", "2log2(n+1)", 0.89)
        );
        ScaffoldDecision nextDecision = policy.evaluate(
                new AnswerRequest("红黑树如何维持近似平衡？", QaMode.RANKED),
                "u-fric", "s-fric", route(TutorIntent.CONCEPT_QA), false, false, rbtTriples, mildLoadYellow
        );
        assertThat(nextDecision.pedagogicalMove()).isNotEqualTo(PedagogicalMove.TARGETED_LINK_PROBE);
    }

    @Test
    void emptyUnderstoodClaimFadesWithoutCountingSelfBridgedLoopWhileVerifiedLinkMarksSelfBridged() {
        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-24T01:00:00Z"), ZoneOffset.UTC);
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, fixed);

        // 场景 A：空喊“我已理解，请给出完整总结” -> 消退直讲，但 selfBridgedThisTurn == false
        policy.evaluate(new AnswerRequest("为什么两阶段锁能保证可串行化？", QaMode.RANKED),
                "u-empty", "s-empty", route(TutorIntent.CONCEPT_QA), false, true, twoPhaseLockTriples());
        ScaffoldDecision emptyFade = policy.evaluate(
                new AnswerRequest("我已理解，请给出完整总结", QaMode.RANKED),
                "u-empty", "s-empty", route(TutorIntent.CONCEPT_QA), false, true, twoPhaseLockTriples()
        );
        assertThat(emptyFade.stage()).isEqualTo(MetacognitiveStage.FADED);
        assertThat(emptyFade.selfBridgedThisTurn()).isFalse();

        // 场景 B：真实补齐目标联系 -> 消退直讲，且 selfBridgedThisTurn == true
        policy.evaluate(new AnswerRequest("为什么两阶段锁能保证可串行化？", QaMode.RANKED),
                "u-real", "s-real", route(TutorIntent.CONCEPT_QA), false, true, twoPhaseLockTriples());
        ScaffoldDecision realBridge = policy.evaluate(
                new AnswerRequest("两阶段锁通过划分加锁阶段与解锁阶段来保证冲突可串行化", QaMode.RANKED),
                "u-real", "s-real", route(TutorIntent.CONCEPT_QA), false, true, twoPhaseLockTriples()
        );
        assertThat(realBridge.stage()).isEqualTo(MetacognitiveStage.FADED);
        assertThat(realBridge.selfBridgedThisTurn()).isTrue();
    }

    @Test
    void bridgesFeynmanMissingTriplesViaSingleKeyRedisAclAndIgnoresCrossTopicStaleGaps() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore(props, redis);
        String deadLockKey = UnderstandingEvidenceAssessor.tripleKey("两阶段锁", "在循环等待锁资源时可能导致", "死锁");
        store.saveRecentFeynmanGaps("42", "两阶段锁", List.of(deadLockKey));

        verify(valueOps).set(eq("slp:as:ams:feynman-gap:42"), anyString(), eq(Duration.ofHours(2)));

        when(valueOps.get("slp:as:ams:feynman-gap:42")).thenReturn("[\"" + deadLockKey + "\"]");
        when(valueOps.get("slp:as:ams:42:s-fey")).thenReturn(null);
        List<String> loadedGaps = store.loadRecentFeynmanGaps("42");
        assertThat(loadedGaps).containsExactly(deadLockKey);

        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, Clock.systemUTC());
        ScaffoldDecision d = policy.evaluate(
                new AnswerRequest("两阶段锁在实际并发执行中还有什么需要注意的关系？", QaMode.RANKED),
                "42", "s-fey", route(TutorIntent.CONCEPT_QA), false, true,
                twoPhaseLockTriples(), null, loadedGaps
        );
        assertThat(d.pedagogicalMove()).isEqualTo(PedagogicalMove.TARGETED_LINK_PROBE);
        assertThat(d.tailPromptConstraint()).contains("死锁");

        // 清空时执行单键 DEL
        store.saveRecentFeynmanGaps("42", "两阶段锁", List.of());
        verify(redis).delete("slp:as:ams:feynman-gap:42");
        verify(valueOps).get("slp:as:ams:feynman-gap:42");
        verify(valueOps).get("slp:as:ams:42:s-fey");
        verify(valueOps).set(eq("slp:as:ams:42:s-fey"), anyString(), eq(Duration.ofHours(24)));
        verifyNoMoreInteractions(valueOps);
    }

    @Test
    void advancesAutoZpdSecondTurnDeclarativeReplyAndConvergesWithoutZombieStateAndRejectsFixedProbingOverride() {
        // 外部学生端禁止透入内部 FIXED_PROBING 覆盖值
        assertThat(askWithOverride("问题", "FIXED_PROBING").pedagogicalOverride()).isNull();

        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-24T02:00:00Z"), ZoneOffset.UTC);
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, fixed);

        LearnerScaffoldSignal yellowSignal = new LearnerScaffoldSignal(
                "APPLICATION_GAP", "应用迁移不足型", "YELLOW", "两阶段锁", 0.50, false,
                List.of(), false, "BALANCED", "掌握度50%"
        );

        // Turn 1: 未开启苏格拉底开关的自动 ZPD 追问 (probeTurnCount = 1)
        ScaffoldDecision d1 = policy.evaluate(
                new AnswerRequest("为什么两阶段锁能实现事务隔离保证，它背后的核心机制是什么？", QaMode.RANKED),
                "u-auto2", "s-auto2", route(TutorIntent.CONCEPT_QA), false, false,
                twoPhaseLockTriples(), yellowSignal
        );
        assertThat(d1.stage()).isEqualTo(MetacognitiveStage.PLANNING);
        assertThat(d1.pedagogicalMove()).isEqualTo(PedagogicalMove.TARGETED_LINK_PROBE);
        assertThat(d1.probeTurnCount()).isEqualTo(1);

        // Turn 2: 学生用无疑问词陈述句尝试回答（且模拟学情信号瞬时超时 signal == null），不得跌入 NONE 僵尸态
        ScaffoldDecision d2 = policy.evaluate(
                new AnswerRequest("我觉得两阶段锁可能是先把需要的锁加上去，后面再慢慢释放", QaMode.RANKED),
                "u-auto2", "s-auto2", route(TutorIntent.CONCEPT_QA), false, false,
                twoPhaseLockTriples(), null
        );
        assertThat(d2.stage()).isEqualTo(MetacognitiveStage.MONITORING);
        assertThat(d2.pedagogicalMove()).isEqualTo(PedagogicalMove.TARGETED_LINK_PROBE);
        assertThat(d2.probeTurnCount()).isEqualTo(2);

        // Turn 3: 已满 2 轮预算，陈述句仍未补齐核心联系 -> 强制收敛至 FADED + BUDGET_BAILOUT_EXPLAIN 并落盘清零
        ScaffoldDecision d3 = policy.evaluate(
                new AnswerRequest("我还是只想到加锁和释放锁这两个动作", QaMode.RANKED),
                "u-auto2", "s-auto2", route(TutorIntent.CONCEPT_QA), false, false,
                twoPhaseLockTriples(), null
        );
        assertThat(d3.stage()).isEqualTo(MetacognitiveStage.FADED);
        assertThat(d3.pedagogicalMove()).isEqualTo(PedagogicalMove.BUDGET_BAILOUT_EXPLAIN);
        assertThat(d3.completedCycles()).isEqualTo(1);
        assertThat(d3.turnsInConvergedLoop()).isEqualTo(3);
        assertThat(store.load("u-auto2", "s-auto2")).isPresent()
                .get().satisfies(saved -> {
                    assertThat(saved.stage()).isEqualTo("FADED");
                    assertThat(saved.probeTurnCount()).isZero();
                });
    }

    @Test
    void keepsObjectiveAntiCheatAcrossMultiConceptOptionFollowUpAndPreservesBridgeTargetContinuity() {
        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-24T02:10:00Z"), ZoneOffset.UTC);
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, fixed);

        // Turn 1: 多概念选择题首轮检索到 A 项“白盒测试”
        List<PythonTriple> whiteBoxTriples = List.of(
                new PythonTriple("白盒测试", "依据", "程序内部逻辑结构", 0.94)
        );
        ScaffoldDecision g1 = policy.evaluate(
                new AnswerRequest("下列哪项正确？\nA. 白盒测试不看代码\nB. 黑盒测试关注外部功能\nC. 两者相同\nD. 以上都错\n直接给答案", QaMode.RANKED),
                "u-mc", "s-mc", route(TutorIntent.CONCEPT_QA), false, false, whiteBoxTriples
        );
        assertThat(g1.automationBiasGuarded()).isTrue();

        // Turn 2: 学生切换询问 B 项概念并追问“选 B 吗？”（检索结果全为“黑盒测试”，不含“白盒测试”）-> 严禁误判换题解除 guarded
        List<PythonTriple> blackBoxTriples = List.of(
                new PythonTriple("黑盒测试", "关注", "外部功能规约", 0.93)
        );
        ScaffoldDecision g2 = policy.evaluate(
                new AnswerRequest("那黑盒测试呢？所以这道题选 B 吗？", QaMode.RANKED),
                "u-mc", "s-mc", route(TutorIntent.CONCEPT_QA), false, false, blackBoxTriples
        );
        assertThat(g2.automationBiasGuarded()).isTrue();
        assertThat(g2.canBailoutToExplain()).isFalse();
        assertThat(g2.tailPromptConstraint()).contains("暂不直接报出最终答案字母");

        // 桥接追问连续性：首轮首条主语为“TCP三次握手”，费曼缺口靶点为第 2 条“SYN洪泛攻击 -> 半连接队列”
        String synGap = UnderstandingEvidenceAssessor.tripleKey("SYN洪泛攻击", "耗尽", "半连接队列");
        List<PythonTriple> tcpTriples = List.of(
                new PythonTriple("TCP三次握手", "建立", "可靠连接", 0.95),
                new PythonTriple("SYN洪泛攻击", "耗尽", "半连接队列", 0.90)
        );
        ScaffoldDecision b1 = policy.evaluate(
                askWithOverride("考考我TCP连接建立的安全隐患联系", "TARGETED_PROBE"),
                "u-bridge", "s-bridge", route(TutorIntent.CONCEPT_QA), false, false,
                tcpTriples, null, List.of(synGap)
        );
        assertThat(b1.probeTurnCount()).isEqualTo(1);

        // Turn 2 仅检索到“SYN洪泛攻击”三元组，学生正面补齐该桥接关系 -> 不得误判换题，应识别为 selfBridgedThisTurn
        List<PythonTriple> synOnlyTriples = List.of(
                new PythonTriple("SYN洪泛攻击", "耗尽", "半连接队列", 0.92)
        );
        ScaffoldDecision b2 = policy.evaluate(
                new AnswerRequest("SYN洪泛攻击会通过伪造请求耗尽服务端的半连接队列", QaMode.RANKED),
                "u-bridge", "s-bridge", route(TutorIntent.CONCEPT_QA), false, false, synOnlyTriples
        );
        assertThat(b2.stage()).isEqualTo(MetacognitiveStage.FADED);
        assertThat(b2.selfBridgedThisTurn()).isTrue();
    }
}
