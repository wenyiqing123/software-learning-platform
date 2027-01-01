package edu.wfust.learning.platform.recommendation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CrossCourseTransferAnalyzerTest {

    @Test
    void findsCrossCourseTransferPriorForColdStartConceptOnly() {
        var target = new CrossCourseTransferAnalyzer.ConceptProfile(201L, 2L, "分布式事务一致性", "分布式事务");
        var sameCourse = new CrossCourseTransferAnalyzer.ConceptProfile(202L, 2L, "事务隔离级别", "事务隔离");
        var otherCourse = new CrossCourseTransferAnalyzer.ConceptProfile(101L, 1L, "数据库事务ACID", "数据库事务");
        var mastery = Map.of(
                201L, 10.0,
                202L, 90.0,
                101L, 86.0
        );

        var prior = CrossCourseTransferAnalyzer.analyze(target, List.of(target, sameCourse, otherCourse), mastery);
        assertThat(prior).isNotNull();
        assertThat(prior.sourceKnowledgePointId()).isEqualTo(101L);
        assertThat(prior.sourceCourseId()).isEqualTo(1L);
        assertThat(prior.estimatedPriorPercent()).isBetween(35, 75);
        assertThat(prior.notice()).contains("不替代本课测验");

        // 已掌握知识点不再重复展示冷启动先验
        var masteredMastery = Map.of(201L, 75.0, 101L, 86.0);
        assertThat(CrossCourseTransferAnalyzer.analyze(target, List.of(target, otherCourse), masteredMastery)).isNull();
    }

    @Test
    void ignoresLowMasterySourcesAndUnrelatedConcepts() {
        var target = new CrossCourseTransferAnalyzer.ConceptProfile(201L, 2L, "TCP拥塞控制", "拥塞控制");
        var weakSameTopic = new CrossCourseTransferAnalyzer.ConceptProfile(101L, 1L, "TCP三次握手", "TCP连接");
        var unrelated = new CrossCourseTransferAnalyzer.ConceptProfile(102L, 1L, "等价类划分", "黑盒测试");
        var mastery = Map.of(201L, 0.0, 101L, 40.0, 102L, 95.0);

        assertThat(CrossCourseTransferAnalyzer.analyze(target, List.of(target, weakSameTopic, unrelated), mastery)).isNull();
    }
}
