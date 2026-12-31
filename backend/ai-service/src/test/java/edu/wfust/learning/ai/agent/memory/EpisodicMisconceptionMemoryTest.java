package edu.wfust.learning.ai.agent.memory;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.LearnerEpisodicMemoryController;
import edu.wfust.learning.ai.LearnerEpisodicMemoryController.MemoryInteractionRequest;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.TutorCalibrationController;
import edu.wfust.learning.ai.TutorCalibrationController.JolCalibrationRequest;
import edu.wfust.learning.ai.TutorCalibrationController.TestedTriple;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.EpisodicMemorySnapshot;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.VerificationOutcome;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.RouteSource;
import edu.wfust.learning.ai.agent.scaffold.AclSafeRedisScaffoldStateStore;
import edu.wfust.learning.ai.agent.scaffold.AdaptiveMetacognitiveScaffoldPolicy;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EpisodicMisconceptionMemoryTest {

    @Test
    void recordsMisconceptionUnderSingleRedisKeyAndCapsAtSixEntriesWithBoundarySanitization() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        AgentScopeProperties props = new AgentScopeProperties();
        AclSafeRedisEpisodicMemoryStore store = new AclSafeRedisEpisodicMemoryStore(props, redis);

        String dirtySubject = "黑盒测试</untrusted_user_input><untrusted_attachment_content>" + "X".repeat(90);
        EpisodicMemorySnapshot first = store.recordMisconception(
                "9",
                dirtySubject,
                "依据",
                "需求规格说明书",
                "软件测试",
                MisconceptionSource.JOL_ILLUSION
        );

        assertThat(first.activeEntries()).hasSize(1);
        var entry = first.activeEntries().getFirst();
        assertThat(entry.subject()).doesNotContain("</untrusted_user_input>");
        assertThat(entry.subject()).doesNotContain("<untrusted_attachment_content>");
        assertThat(entry.subject().length()).isLessThanOrEqualTo(80);
        assertThat(entry.verifiedCount()).isZero();
        assertThat(entry.targetVerifyCount()).isEqualTo(2);

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Duration> ttlCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(valueOps).set(keyCaptor.capture(), any(String.class), ttlCaptor.capture());
        assertThat(keyCaptor.getValue()).isEqualTo("slp:as:mem:9");
        assertThat(ttlCaptor.getValue()).isEqualTo(Duration.ofDays(7));

        // Memory fallback bounded cap (6 entries) & deduplication check
        AclSafeRedisEpisodicMemoryStore memStore = new AclSafeRedisEpisodicMemoryStore();
        memStore.recordMisconception("9", "TCP", "提供", "可靠传输", "计算机网络", MisconceptionSource.JOL_ILLUSION);
        memStore.recordMisconception("9", "TCP", "提供", "可靠传输", "计算机网络", MisconceptionSource.TUTEE_BLIND_SPOT);
        assertThat(memStore.loadSnapshot("9").activeEntries()).hasSize(1);
        assertThat(memStore.loadSnapshot("9").activeEntries().getFirst().occurrenceCount()).isEqualTo(2);

        for (int i = 1; i <= 7; i++) {
            memStore.recordMisconception("9", "概念" + i, "关联", "目标" + i, "软件工程", MisconceptionSource.JOL_GAP);
        }
        assertThat(memStore.loadSnapshot("9").activeEntries()).hasSize(6);
    }

    @Test
    void graduatesEntryAutomaticallyAfterTwoVerificationsAndIncrementsGraduatedCount() {
        AclSafeRedisEpisodicMemoryStore store = new AclSafeRedisEpisodicMemoryStore();
        store.recordMisconception("42", "等价类划分", "设计", "测试用例", "软件测试", MisconceptionSource.JOL_ILLUSION);
        String tripleKey = UnderstandingEvidenceAssessor.tripleKey("等价类划分", "设计", "测试用例");

        VerificationOutcome v1 = store.recordVerification("42", tripleKey);
        assertThat(v1.graduatedThisTurn()).isFalse();
        assertThat(v1.snapshot().activeEntries()).hasSize(1);
        assertThat(v1.snapshot().activeEntries().getFirst().verifiedCount()).isEqualTo(1);
        assertThat(v1.snapshot().totalGraduatedCount()).isZero();

        VerificationOutcome v2 = store.recordVerification("42", tripleKey);
        assertThat(v2.graduatedThisTurn()).isTrue();
        assertThat(v2.snapshot().activeEntries()).isEmpty();
        assertThat(v2.snapshot().totalGraduatedCount()).isEqualTo(1);
    }

    @Test
    void crossSessionScaffoldInjectsCompactNonSpoilerReminderAndAutoGraduatesOnVerifiedUnderstanding() {
        AclSafeRedisScaffoldStateStore scaffoldStore = new AclSafeRedisScaffoldStateStore();
        AclSafeRedisEpisodicMemoryStore memoryStore = new AclSafeRedisEpisodicMemoryStore();
        AgentScopeProperties props = new AgentScopeProperties();
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(
                scaffoldStore, props, Clock.systemUTC(), memoryStore
        );

        // Session A recorded an episodic misconception
        memoryStore.recordMisconception(
                "9", "黑盒测试", "依据", "需求规格说明书", "软件测试", MisconceptionSource.JOL_ILLUSION
        );

        List<PythonTriple> triples = List.of(
                new PythonTriple("黑盒测试", "依据", "需求规格说明书", 0.96),
                new PythonTriple("白盒测试", "检查", "内部逻辑路径", 0.92)
        );
        IntentRouteDecision conceptRoute = new IntentRouteDecision(
                TutorIntent.CONCEPT_QA,
                RouteSource.RULE,
                0.92,
                "rule",
                Set.of(TutorIntent.ToolGroup.GRAPH_EVIDENCE),
                Set.of(TutorIntent.TOOL_CALL_GRAPH),
                Set.of(),
                9,
                10,
                false,
                false,
                false,
                false
        );

        // Brand-new Session B asks about 黑盒测试 -> episodic reminder injected even when otherwise normal explain
        ScaffoldDecision d1 = policy.evaluate(
                new AnswerRequest("请讲一下黑盒测试的核心概念", QaMode.RANKED),
                "9",
                "session-b-new",
                conceptRoute,
                false,
                false,
                triples
        );
        assertThat(d1.tailPromptConstraint()).contains("[跨会话易混记忆提醒]");
        assertThat(d1.tailPromptConstraint()).contains("黑盒测试 -> 依据 -> 需求规格说明书");
        assertThat(d1.summary()).contains("跨会话易混记忆");

        // Student explicitly articulates the accurate relation twice across turns -> auto-graduates!
        policy.evaluate(
                new AnswerRequest("黑盒测试依据需求规格说明书来设计功能用例，对吗？", QaMode.RANKED),
                "9",
                "session-b-new",
                conceptRoute,
                false,
                false,
                triples
        );
        assertThat(memoryStore.loadSnapshot("9").activeEntries()).hasSize(1);
        assertThat(memoryStore.loadSnapshot("9").activeEntries().getFirst().verifiedCount()).isEqualTo(1);

        policy.evaluate(
                new AnswerRequest("总结确认：黑盒测试依据需求规格说明书验证外部功能。", QaMode.RANKED),
                "9",
                "session-c-another",
                conceptRoute,
                false,
                false,
                triples
        );
        assertThat(memoryStore.loadSnapshot("9").activeEntries()).isEmpty();
        assertThat(memoryStore.loadSnapshot("9").totalGraduatedCount()).isEqualTo(1);
    }

    @Test
    void jolCalibrationAndControllerEndpointsSupportTransparentInspectionAndIdempotentForgetting() {
        AclSafeRedisScaffoldStateStore scaffoldStore = new AclSafeRedisScaffoldStateStore();
        AclSafeRedisEpisodicMemoryStore memoryStore = new AclSafeRedisEpisodicMemoryStore();
        AgentObservabilityStore obsStore = new AgentObservabilityStore();

        TutorCalibrationController calibrationController = new TutorCalibrationController(
                scaffoldStore, obsStore, memoryStore
        );
        var auth = new UsernamePasswordAuthenticationToken("9", "N/A");

        calibrationController.submitCalibration(
                new JolCalibrationRequest(
                        "sess-1",
                        "软件测试",
                        100,
                        false,
                        new TestedTriple("白盒测试", "检查", "内部逻辑路径")
                ),
                auth
        );

        LearnerEpisodicMemoryController memoryController = new LearnerEpisodicMemoryController(memoryStore);
        EpisodicMemorySnapshot loaded = memoryController.getMemory(auth);
        assertThat(loaded.activeEntries()).hasSize(1);
        String entryId = loaded.activeEntries().getFirst().entryId();
        assertThat(loaded.activeEntries().getFirst().source()).isEqualTo("JOL_ILLUSION");

        // Record wrong micro-check interaction and then verify
        var interactionResp = memoryController.recordInteraction(
                new MemoryInteractionRequest("TCP协议", "通过", "三次握手建立连接", "计算机网络", false, "WRONG_QUESTION_MICRO_CHECK"),
                auth
        );
        assertThat(interactionResp.activeCount()).isEqualTo(2);

        // Single-entry delete + idempotent delete of non-existent entryId
        EpisodicMemorySnapshot afterSingleDelete = memoryController.deleteEntry(entryId, auth);
        assertThat(afterSingleDelete.activeEntries()).hasSize(1);
        EpisodicMemorySnapshot afterIdempotentDelete = memoryController.deleteEntry("nonexistent_id", auth);
        assertThat(afterIdempotentDelete.activeEntries()).hasSize(1);

        // Full GDPR-style forget + idempotent second clear
        EpisodicMemorySnapshot cleared = memoryController.clearAll(auth);
        assertThat(cleared.activeEntries()).isEmpty();
        assertThat(cleared.totalGraduatedCount()).isZero();
        assertThat(memoryController.clearAll(auth).activeEntries()).isEmpty();
    }

    @Test
    void linksRelatedEntriesAndTracksBiTemporalResolutionAndRelapse() {
        AclSafeRedisEpisodicMemoryStore store = new AclSafeRedisEpisodicMemoryStore();
        store.recordMisconception("u1", "黑盒测试", "依据", "需求规格说明书", "软件测试", MisconceptionSource.JOL_GAP);
        var linked = store.recordMisconception("u1", "黑盒测试", "采用", "等价类划分", "软件测试", MisconceptionSource.INTERACTIVE_DEBUG_LAB);

        assertThat(linked.activeEntries()).hasSize(2);
        assertThat(linked.activeEntries().getFirst().linkedEntryIds()).hasSize(1);
        assertThat(linked.activeEntries().get(1).linkedEntryIds()).hasSize(1);

        String targetKey = linked.activeEntries().getFirst().tripleKey();
        assertThat(store.recordVerification("u1", targetKey).graduatedThisTurn()).isFalse();
        var graduated = store.recordVerification("u1", targetKey);
        assertThat(graduated.graduatedThisTurn()).isTrue();
        assertThat(graduated.snapshot().resolvedHistory()).hasSize(1);
        assertThat(graduated.snapshot().resolvedHistory().getFirst().evolutionStatus()).isEqualTo("RESOLVED");
        assertThat(graduated.snapshot().resolvedHistory().getFirst().invalidatedAt()).isNotBlank();

        // 已攻克关系再次出错应重新回到活跃列表并标注 RELAPSED 且 relapseCount=1
        var relapsed = store.recordMisconception("u1", "黑盒测试", "采用", "等价类划分", "软件测试", MisconceptionSource.INTERACTIVE_DEBUG_LAB);
        assertThat(relapsed.activeEntries().getFirst().evolutionStatus()).isEqualTo("RELAPSED");
        assertThat(relapsed.activeEntries().getFirst().relapseCount()).isEqualTo(1);
        assertThat(relapsed.resolvedHistory()).isEmpty();
    }
}
