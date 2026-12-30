package edu.wfust.learning.platform.search;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

class HighlightSegmentParserTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void parsesSentinelMarkersSafelyWithoutInjectingHtml() {
        String raw = "介绍 [[SLP_HL]]<script>alert(1)</script>[[/SLP_HL]] 与 [[SLP_HL]]黑盒测试[[/SLP_HL]] 的边界";
        var segments = HighlightSegmentParser.parseSentinel(raw);
        assertThat(segments).containsExactly(
                new SearchModels.HighlightSegment("介绍 ", false),
                new SearchModels.HighlightSegment("<script>alert(1)</script>", true),
                new SearchModels.HighlightSegment(" 与 ", false),
                new SearchModels.HighlightSegment("黑盒测试", true),
                new SearchModels.HighlightSegment(" 的边界", false)
        );
        assertThat(HighlightSegmentParser.stripSentinel(raw))
                .isEqualTo("介绍 <script>alert(1)</script> 与 黑盒测试 的边界");
    }

    @Test
    void buildsFallbackSnippetWithWindowAndCaseInsensitiveHighlight() {
        String body = "软件工程前置知识说明。".repeat(12) + " 在进行等价类划分和 BVA 边界值分析时应优先覆盖离点。 " + "后续巩固说明。".repeat(8);
        var res = HighlightSegmentParser.buildFallbackSnippet(body, "等价类 bva", 90);
        assertThat(res.snippet()).contains("等价类").contains("BVA");
        assertThat(res.segments()).anyMatch(seg -> seg.matched() && seg.text().equals("等价类"));
        assertThat(res.segments()).anyMatch(seg -> seg.matched() && seg.text().equalsIgnoreCase("bva"));
    }

    @Test
    void extractsCourseSectionPlainTextFromJsonContentAndObjectives() {
        String objectives = "[\"理解需求边界\",\"写出可测试验收条件\"]";
        String content = "[{\"heading\":\"需求分析\",\"paragraphs\":[\"区分业务目标与实现方案。\"]},{\"url\":\"https://example.com/skip\"}]";
        String plain = HighlightSegmentParser.extractCourseSectionPlainText(json, content, objectives);
        assertThat(plain).contains("理解需求边界", "需求分析", "区分业务目标与实现方案")
                .doesNotContain("https://example.com/skip");
    }
}
