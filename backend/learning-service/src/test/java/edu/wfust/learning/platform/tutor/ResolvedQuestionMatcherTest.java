package edu.wfust.learning.platform.tutor;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ResolvedQuestionMatcherTest {

    @Test
    void filtersOutGreetingsAcknowledgmentsAndInvalidShortInputs() {
        assertThat(ResolvedQuestionMatcher.isNonQuestionOrChitchat("你好")).isTrue();
        assertThat(ResolvedQuestionMatcher.isNonQuestionOrChitchat("谢谢老师！")).isTrue();
        assertThat(ResolvedQuestionMatcher.isNonQuestionOrChitchat("在吗？")).isTrue();
        assertThat(ResolvedQuestionMatcher.isNonQuestionOrChitchat("??? 1234")).isTrue();
        assertThat(ResolvedQuestionMatcher.isNonQuestionOrChitchat("领域事件和集成事件有何区别？")).isFalse();
        assertThat(ResolvedQuestionMatcher.isNonQuestionOrChitchat("什么是DDD架构")).isFalse();
    }

    @Test
    void matchesEquivalentCourseQuestionsWhileRejectingUnrelatedTopics() {
        var candidates = List.of(
                new ResolvedQuestionMatcher.ResolvedCandidate(
                        11L,
                        "领域事件与集成事件该如何选型？",
                        "领域事件面向同一限界上下文解耦，集成事件面向跨服务异步通信。",
                        "张老师",
                        "领域建模",
                        LocalDateTime.of(2026, 11, 28, 10, 0)),
                new ResolvedQuestionMatcher.ResolvedCandidate(
                        12L,
                        "需求规格说明书和可行性报告的区别是什么？",
                        "可行性报告聚焦立项评估，需求规格说明书界定系统功能与非功能需求。",
                        "李老师",
                        "需求分析",
                        LocalDateTime.of(2026, 11, 27, 10, 0))
        );

        var matched = ResolvedQuestionMatcher.findBestMatch("领域事件和集成事件有何区别？", candidates);
        assertThat(matched).isPresent();
        assertThat(matched.get().candidate().id()).isEqualTo(11L);

        var rejectedPartial = ResolvedQuestionMatcher.findBestMatch("需求规格说明书如何编写？", candidates);
        assertThat(rejectedPartial).isEmpty();

        var rejectedUnrelated = ResolvedQuestionMatcher.findBestMatch("数据库索引怎么优化？", candidates);
        assertThat(rejectedUnrelated).isEmpty();
    }
}
