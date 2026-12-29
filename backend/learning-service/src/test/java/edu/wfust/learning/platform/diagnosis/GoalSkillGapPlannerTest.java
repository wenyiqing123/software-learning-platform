package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GoalSkillGapRequest;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GoalSkillGapResponse;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.NodeState;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GoalSkillGapPlannerTest {

    private static NodeState node(long id, String name, List<Long> prereqs, double thetaPercent, boolean weak, String urgency) {
        return new NodeState(
                id, 1L, 10L, name, name, (int) id, prereqs,
                thetaPercent / 100.0, thetaPercent, thetaPercent, null,
                thetaPercent, thetaPercent, 1L, urgency,
                3, weak ? 1 : 0, 0L, 0,
                weak, thetaPercent >= 60, id, name + "小节", null, null, 0, "DUE".equals(urgency)
        );
    }

    @Test
    void skipsMasteredPrerequisitesOrdersGapTopologicallyAndRespectsMinuteBudget() {
        List<NodeState> states = List.of(
                node(1, "软件工程概论", List.of(), 88.0, false, "FRESH"),
                node(2, "黑盒测试", List.of(1L), 32.0, true, "FRESH"),
                node(3, "等价类划分", List.of(2L), 25.0, true, "FRESH"),
                node(4, "边界值分析", List.of(2L), 40.0, true, "FRESH")
        );

        GoalSkillGapResponse resp = GoalSkillGapPlanner.plan(
                states, new GoalSkillGapRequest(1L, "冲刺等价类划分与边界值分析", List.of(), 45));

        assertThat(resp.masteredSkipCount()).isEqualTo(1);
        assertThat(resp.savedMinutes()).isEqualTo(15);
        assertThat(resp.gapSkillCount()).isEqualTo(3);
        assertThat(resp.sprintSteps()).isNotEmpty();
        assertThat(resp.sprintSteps().get(0).name()).isEqualTo("黑盒测试");
        assertThat(resp.plannedMinutes()).isLessThanOrEqualTo(45);
        assertThat(resp.overflowSteps()).isNotEmpty();
    }

    @Test
    void fallsBackToWeakHubsWhenGoalTextMatchesNothing() {
        List<NodeState> states = List.of(
                node(1, "软件测试", List.of(), 20.0, true, "FRESH"),
                node(2, "需求分析", List.of(), 85.0, false, "FRESH")
        );
        GoalSkillGapResponse resp = GoalSkillGapPlanner.plan(
                states, new GoalSkillGapRequest(1L, "完全无关目标关键词", List.of(), 60));

        assertThat(resp.mappingMode()).isEqualTo("FALLBACK_WEAK_HUBS");
        assertThat(resp.matchedTargetNames()).containsExactly("软件测试");
    }
}
