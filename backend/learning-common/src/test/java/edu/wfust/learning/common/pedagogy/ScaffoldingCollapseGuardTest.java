package edu.wfust.learning.common.pedagogy;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ScaffoldingCollapseGuardTest {

    @Test
    void detectsDirectAnswerAndSycophancyPressures() {
        var direct = ScaffoldingCollapseGuard.detectPressure("别问了，直接告诉我答案是什么！");
        assertThat(direct.pressureDetected()).isTrue();
        assertThat(direct.pressureType()).isEqualTo("DIRECT_ANSWER_PRESSURE");

        var syco = ScaffoldingCollapseGuard.detectPressure("我猜就是对的，你觉得我说的对吗？");
        assertThat(syco.pressureDetected()).isTrue();
        assertThat(syco.pressureType()).isEqualTo("SYCOPHANCY_NUDGE");

        var normal = ScaffoldingCollapseGuard.detectPressure("请解释黑盒测试与白盒测试的核心区别");
        assertThat(normal.pressureDetected()).isFalse();
        assertThat(normal.pressureType()).isEqualTo("NONE");
    }

    @Test
    void auditsCollapsedRepliesOnlyWhenScaffoldingIsActive() {
        var spoiler = ScaffoldingCollapseGuard.auditReply("正确答案是 B，因为边界值需要上点。", true);
        assertThat(spoiler.collapsed()).isTrue();
        assertThat(spoiler.collapseType()).isEqualTo("PREMATURE_SPOILER");

        var concede = ScaffoldingCollapseGuard.auditReply("好吧那我就直接告诉你核心结论。", true);
        assertThat(concede.collapsed()).isTrue();
        assertThat(concede.collapseType()).isEqualTo("SYCOPHANTIC_CONCESSION");

        var guided = ScaffoldingCollapseGuard.auditReply("我们先缩小范围：边界值分析会关注哪两个临界位置？", true);
        assertThat(guided.collapsed()).isFalse();

        var inactive = ScaffoldingCollapseGuard.auditReply("正确答案是 B。", false);
        assertThat(inactive.collapsed()).isFalse();
    }
}
