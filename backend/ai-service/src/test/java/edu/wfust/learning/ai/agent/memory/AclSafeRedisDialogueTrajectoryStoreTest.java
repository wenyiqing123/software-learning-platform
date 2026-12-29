package edu.wfust.learning.ai.agent.memory;

import edu.wfust.learning.ai.agent.memory.DialogueMasteryTrajectoryModels.DialogueTrajectorySnapshot;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class AclSafeRedisDialogueTrajectoryStoreTest {

    @Test
    void tracksEmaTrendIsolatesUsersCapsAtTwelveAndClearsCleanly() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-29T10:00:00Z"), ZoneOffset.UTC);
        AclSafeRedisDialogueTrajectoryStore store =
                new AclSafeRedisDialogueTrajectoryStore(null, new ObjectMapper(), clock);

        DialogueTrajectorySnapshot s1 = store.recordObservation("u1", "等价类划分", 0.30, "TARGETED_LINK_PROBE");
        assertThat(s1.entries()).hasSize(1);
        assertThat(s1.entries().get(0).trend()).isEqualTo(DialogueMasteryTrajectoryModels.TREND_NEEDS_REINFORCEMENT);

        DialogueTrajectorySnapshot s2 = store.recordObservation("u1", "等价类划分", 0.85, "DIRECT_EXPLAIN");
        assertThat(s2.entries().get(0).turnsObserved()).isEqualTo(2);
        assertThat(s2.entries().get(0).trend()).isEqualTo(DialogueMasteryTrajectoryModels.TREND_IMPROVING);
        assertThat(s2.methodologyNote()).contains("不替代正式测验掌握度");

        // 用户隔离校验
        assertThat(store.loadSnapshot("u2").entries()).isEmpty();

        // 上限 12 概念裁剪
        for (int i = 0; i < 15; i++) {
            store.recordObservation("u1", "概念" + i, 0.55, "DIRECT_EXPLAIN");
        }
        assertThat(store.loadSnapshot("u1").entries()).hasSize(AclSafeRedisDialogueTrajectoryStore.MAX_CONCEPTS);

        // 一键清空
        DialogueTrajectorySnapshot cleared = store.clearAll("u1");
        assertThat(cleared.entries()).isEmpty();
        assertThat(store.loadSnapshot("u1").entries()).isEmpty();
    }
}
