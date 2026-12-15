package edu.wfust.learning.ai.agent.workspace;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceDiffGeneratorTest {

    @Test
    void generatesUnifiedDiffWithAddedAndRemovedLineCounts() {
        String oldText = """
                # 软件工程复习
                ## 需求分析
                - 数据流图
                ## 设计阶段
                - 模块化""";
        String newText = """
                # 软件工程复习
                ## 需求分析
                - 数据流图（补充父子图平衡）
                - 状态转换图
                ## 设计阶段
                - 模块化""";

        WorkspaceDiffGenerator.DiffResult diff = WorkspaceDiffGenerator.generateUnifiedDiff(oldText, newText, 1);

        assertThat(diff.addedLines()).isEqualTo(2);
        assertThat(diff.removedLines()).isEqualTo(1);
        assertThat(diff.unifiedDiff())
                .contains("@@")
                .contains("-- data".replace("-- data", "- - 数据流图"))
                .contains("+ - 数据流图（补充父子图平衡）")
                .contains("+ - 状态转换图");
    }

    @Test
    void handlesCreationFromEmptyAndNoOpDiffCleanly() {
        WorkspaceDiffGenerator.DiffResult created = WorkspaceDiffGenerator.generateUnifiedDiff("", "第一行\n第二行", 1);
        assertThat(created.addedLines()).isEqualTo(2);
        assertThat(created.removedLines()).isZero();
        assertThat(created.unifiedDiff()).contains("+ 第一行").contains("+ 第二行");

        WorkspaceDiffGenerator.DiffResult identical = WorkspaceDiffGenerator.generateUnifiedDiff("相同内容", "相同内容", 1);
        assertThat(identical.addedLines()).isZero();
        assertThat(identical.removedLines()).isZero();
    }
}
