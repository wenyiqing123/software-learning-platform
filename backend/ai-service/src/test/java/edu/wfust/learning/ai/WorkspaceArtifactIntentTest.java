package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService;
import edu.wfust.learning.ai.client.PythonEntity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceArtifactIntentTest {

    @Test
    void detectsMarkdownWorkspaceExportAndDerivesSafeTopicFilename() {
        var intent = WorkspaceArtifactIntent.detect(
                "请把MySQL相关知识点整理成 高频面试题清单，导出为md文件写入工作区",
                List.of(new PythonEntity("MySQL", "MySQL", "CONCEPT", 0.95))
        ).orElseThrow();

        assertThat(intent.extension()).isEqualTo(".md");
        assertThat(intent.filename()).isEqualTo("MySQL高频面试题清单.md");
        assertThat(SessionWorkspaceFileService.validateFilename(intent.filename())).isEqualTo("MySQL高频面试题清单.md");
        assertThat(WorkspaceArtifactIntent.isStudySynthesisRequest("请把MySQL相关知识点整理成 高频面试题清单，导出为md文件写入工作区"))
                .isTrue();
    }

    @Test
    void preservesExplicitFilenameAndStripsCodeFencesAppropriately() {
        var csvIntent = WorkspaceArtifactIntent.detect(
                "把错题核心对比导出并保存为 SQL_Review_01.csv",
                List.of()
        ).orElseThrow();

        assertThat(csvIntent.extension()).isEqualTo(".csv");
        assertThat(csvIntent.filename()).isEqualTo("SQL_Review_01.csv");

        String mmdRaw = "已整理流程如下：\n```mermaid\nflowchart TD\nA-->B\n```";
        assertThat(WorkspaceArtifactIntent.normalizeArtifactContent(mmdRaw, ".mmd"))
                .isEqualTo("flowchart TD\nA-->B");

        String mdWithSqlInside = "# MySQL 面试题\n\n```sql\nSELECT * FROM t;\n```\n\n1. 注意聚簇索引。";
        assertThat(WorkspaceArtifactIntent.normalizeArtifactContent(mdWithSqlInside, ".md"))
                .isEqualTo(mdWithSqlInside);

        String wholeMdFenced = "```markdown\n# MySQL 讲义\n要点一\n```";
        assertThat(WorkspaceArtifactIntent.normalizeArtifactContent(wholeMdFenced, ".md"))
                .isEqualTo("# MySQL 讲义\n要点一");
    }

    @Test
    void doesNotMisclassifyOrdinaryQuestionsAsWorkspaceWrites() {
        assertThat(WorkspaceArtifactIntent.detect("黑盒测试与白盒测试的核心区别是什么？", List.of())).isEmpty();
        assertThat(WorkspaceArtifactIntent.isStudySynthesisRequest("黑盒测试与白盒测试的核心区别是什么？")).isFalse();
        assertThat(WorkspaceArtifactIntent.toRetrievalQuery("黑盒测试与白盒测试的核心区别是什么？"))
                .isEqualTo("黑盒测试与白盒测试的核心区别是什么？");
    }

    @Test
    void detectsNaturalWorkspaceTextEditAndExtractsCleanTopicQuery() {
        var intent = WorkspaceArtifactIntent.detect(
                "将工作区内文本文件内容修改成mysql的存储引擎",
                List.of(new PythonEntity("MySQL", "MySQL", "CONCEPT", 0.95))
        ).orElseThrow();

        assertThat(intent.extension()).isEqualTo(".txt");
        assertThat(intent.filename()).endsWith(".txt");
        assertThat(intent.filename()).contains("mysql");
        assertThat(SessionWorkspaceFileService.validateFilename(intent.filename())).isEqualTo(intent.filename());
        assertThat(WorkspaceArtifactIntent.toRetrievalQuery("将工作区内文本文件内容修改成mysql的存储引擎"))
                .isEqualTo("mysql的存储引擎");
    }

    @Test
    void stripsExportBoilerplateForRetrievalAndCollapsesGreedyRepetitionWithoutHarmingCode() {
        assertThat(WorkspaceArtifactIntent.toRetrievalQuery(
                "请把MySQL相关知识点整理成 高频面试题清单，导出为md文件写入工作区"))
                .isEqualTo("MySQL");
        assertThat(WorkspaceArtifactIntent.toRetrievalQuery(
                "请把MySQL的DDL和DML整理成高频面试题清单，导出为md文件写入工作区"))
                .isEqualTo("MySQL的DDL和DML");
        assertThat(WorkspaceArtifactIntent.toRetrievalQuery(
                "请把黑盒测试与白盒测试对比整理成复习讲义，写入工作区"))
                .isEqualTo("黑盒测试与白盒测试对比");

        String repeated = """
                # MySQL 讲义
                - **mysql 命令**：连接数据库。
                - **mysql 命令**：连接数据库。
                - **mysql 命令**：连接数据库。
                - **cp 命令**：复制文件。
                - **cp -r 命令**：递归复制。
                - **cp 命令**：复制文件。
                - **cp -r 命令**：递归复制。
                ```sql
                SELECT 1;
                SELECT 1;
                ```
                """;
        String collapsed = WorkspaceArtifactIntent.collapseRepetitiveLines(repeated);
        assertThat(collapsed).contains("SELECT 1;\nSELECT 1;");
        assertThat(collapsed.split("mysql 命令", -1)).hasSize(2);
        assertThat(collapsed.split("cp 命令", -1)).hasSize(2);
    }

    @Test
    void distinguishesWorkspaceEditsAndExplicitFormatHints() {
        assertThat(WorkspaceArtifactIntent.isWorkspaceEditRequest("将工作区内文本文件内容修改成mysql的存储引擎")).isTrue();
        assertThat(WorkspaceArtifactIntent.isWorkspaceEditRequest("将工作区中文件内容修改为123")).isTrue();
        assertThat(WorkspaceArtifactIntent.isWorkspaceEditRequest("请把MySQL相关知识点整理成高频面试题清单写入工作区")).isFalse();

        assertThat(WorkspaceArtifactIntent.hasExplicitFormatHint("将工作区内文本文件内容修改成mysql的存储引擎")).isTrue();
        assertThat(WorkspaceArtifactIntent.hasExplicitFormatHint("把cmd命令整理成复习讲义写入工作区")).isFalse();
        assertThat(WorkspaceArtifactIntent.hasExplicitFormatHint("写入工作区 example.csv")).isTrue();
    }
}
