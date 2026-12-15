package edu.wfust.learning.ai.agent.fanout;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ComplexLearningQueryClassifierTest {

    @Test
    void triggersParallelFanoutOnlyWhenBothLearnerAndGraphSignalsPresent() {
        AgentScopeProperties props = new AgentScopeProperties();
        ComplexLearningQueryClassifier classifier = new ComplexLearningQueryClassifier(props);

        // 单维学情提问：只命中个人学情维度，不触发并行 Fanout
        var learnerOnly = classifier.classify(new AnswerRequest(
                "分析我的软件测试薄弱点和今日学习计划", QaMode.RANKED));
        assertThat(learnerOnly.parallelFanout()).isFalse();
        assertThat(learnerOnly.matchedLearnerSignals()).isNotEmpty();
        assertThat(learnerOnly.matchedGraphSignals()).isEmpty();

        // 单维图谱概念提问：只命中图谱维度，不触发并行 Fanout
        var graphOnly = classifier.classify(new AnswerRequest(
                "黑盒测试与等价类划分在知识图谱中有什么先修关系？", QaMode.RANKED));
        assertThat(graphOnly.parallelFanout()).isFalse();
        assertThat(graphOnly.matchedGraphSignals()).isNotEmpty();

        // 复合多维请求：同时涉及个人薄弱点/错题/复习与图谱关联/先修路径 -> 触发并行 Fanout
        var complex = classifier.classify(new AnswerRequest(
                "结合我的错题与薄弱点掌握度，分析软件测试与边界值分析的先修路径和知识图谱关系，制定复习计划",
                QaMode.RANKED));
        assertThat(complex.parallelFanout()).isTrue();
        assertThat(complex.matchedLearnerSignals()).isNotEmpty();
        assertThat(complex.matchedGraphSignals()).isNotEmpty();

        // DIRECT 实验模式或开关关闭均不触发
        props.getFanout().setEnabled(false);
        assertThat(classifier.classify(new AnswerRequest(
                "结合我的错题与薄弱点掌握度，分析先修路径和知识图谱关系", QaMode.RANKED)).parallelFanout()).isFalse();
        props.getFanout().setEnabled(true);
        assertThat(classifier.classify(new AnswerRequest(
                "结合我的错题与薄弱点掌握度，分析先修路径和知识图谱关系", QaMode.DIRECT)).parallelFanout()).isFalse();
        assertThat(classifier.classify(new AnswerRequest(
                "", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "s1", false)).parallelFanout()).isFalse();
    }
}
