package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.KgMisconceptionInjector.CritiqueCheck;
import edu.wfust.learning.common.pedagogy.KgMisconceptionInjector.FlawType;
import edu.wfust.learning.common.pedagogy.KgMisconceptionInjector.InjectedMisconception;
import edu.wfust.learning.common.pedagogy.KgMisconceptionInjector.TripleFact;
import edu.wfust.learning.common.pedagogy.MetacognitiveCalibrationEvaluator.CalibrationQuadrant;
import edu.wfust.learning.common.pedagogy.MetacognitiveCalibrationEvaluator.CalibrationResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class MetacognitiveCalibrationAndInjectorTest {

    @Test
    void evaluatesFourJolQuadrantsAndClampsOutOfRangeInputsSafely() {
        // 1. 高自信但答错 -> 流畅性错觉（假懂预警），触发补链回灌
        CalibrationResult illusion = MetacognitiveCalibrationEvaluator.evaluate(
                100, false, "黑盒测试", "依据", "软件需求规格说明");
        assertEquals(CalibrationQuadrant.ILLUSION_OF_COMPETENCE, illusion.quadrant());
        assertEquals(1.0, illusion.confidence(), 1e-6);
        assertEquals(1.0, illusion.signedBias(), 1e-6);
        assertEquals(1.0, illusion.absoluteError(), 1e-6);
        assertEquals(1.0, illusion.brierScore(), 1e-6);
        assertTrue(illusion.shouldQueueRemediation());
        assertTrue(illusion.feedbackMessage().contains("黑盒测试"));

        // 2. 高自信且答对 -> 精准掌握
        CalibrationResult mastery = MetacognitiveCalibrationEvaluator.evaluate(
                75, true, "黑盒测试", "依据", "软件需求规格说明");
        assertEquals(CalibrationQuadrant.CALIBRATED_MASTERY, mastery.quadrant());
        assertEquals(-0.25, mastery.signedBias(), 1e-6);
        assertEquals(0.25, mastery.absoluteError(), 1e-6);
        assertEquals(0.0625, mastery.brierScore(), 1e-6);
        assertFalse(mastery.shouldQueueRemediation());

        // 3. 低自信但答对 -> 低估掌握
        CalibrationResult underconfident = MetacognitiveCalibrationEvaluator.evaluate(
                25, true, "白盒测试", "检查", "内部逻辑路径");
        assertEquals(CalibrationQuadrant.UNDERCONFIDENT_MASTERY, underconfident.quadrant());
        assertEquals(-0.75, underconfident.signedBias(), 1e-6);
        assertEquals(0.5625, underconfident.brierScore(), 1e-6);
        assertFalse(underconfident.shouldQueueRemediation());

        // 4. 低自信且答错 -> 诚实识别盲区，仍需排入后续巩固补链
        CalibrationResult gap = MetacognitiveCalibrationEvaluator.evaluate(
                50, false, "等价类划分", "配合", "边界值分析");
        assertEquals(CalibrationQuadrant.CALIBRATED_GAP, gap.quadrant());
        assertEquals(0.50, gap.signedBias(), 1e-6);
        assertEquals(0.25, gap.brierScore(), 1e-6);
        assertTrue(gap.shouldQueueRemediation());

        // 5. 越界输入钳制不产生 NaN / Infinity
        CalibrationResult clamped = MetacognitiveCalibrationEvaluator.evaluate(
                180, false, null, null, null);
        assertEquals(1.0, clamped.confidence(), 1e-6);
        assertTrue(Double.isFinite(clamped.brierScore()));
    }

    @Test
    void injectsDeterministicMisconceptionsWithoutCollidingWithTrueTriples() {
        List<TripleFact> triples = List.of(
                new TripleFact("需求分析", "前置于", "系统设计", "仅在明确用户业务目标后开展"),
                new TripleFact("黑盒测试", "关注", "外部功能规约", ""),
                new TripleFact("白盒测试", "关注", "内部代码控制流", "")
        );
        Set<String> trueSigs = triples.stream()
                .map(t -> t.subject() + "|" + t.predicate() + "|" + t.object())
                .collect(Collectors.toSet());

        InjectedMisconception round1 = KgMisconceptionInjector.inject("软件测试与工程", triples, 1).orElseThrow();
        InjectedMisconception round2 = KgMisconceptionInjector.inject("软件测试与工程", triples, 2).orElseThrow();
        InjectedMisconception round3 = KgMisconceptionInjector.inject("软件测试与工程", triples, 3).orElseThrow();

        // 多轮轮换能够覆盖不同类型破绽且绝不造出本就为真的三元组
        Set<FlawType> types = Set.of(round1.flawType(), round2.flawType(), round3.flawType());
        assertTrue(types.size() >= 2, "多轮挑战应轮换不同迷思类型");
        for (InjectedMisconception m : List.of(round1, round2, round3)) {
            assertFalse(m.corruptedStatement().isBlank());
            assertFalse(m.nonSpoilerHint().contains(m.groundTruth().object()),
                    "非剧透提示不得直接泄露标准宾语答案");
            if (m.corruptedTriple() != null) {
                String badSig = m.corruptedTriple().subject() + "|" + m.corruptedTriple().predicate()
                        + "|" + m.corruptedTriple().object();
                assertFalse(trueSigs.contains(badSig), "注入的错误三元组严禁与真实子图事实重合: " + badSig);
            }
        }
    }

    @Test
    void verifiesStudentCritiqueAlignedWithV20FeynmanFormula() {
        List<TripleFact> triples = List.of(
                new TripleFact("需求分析", "前置于", "系统设计", ""),
                new TripleFact("系统设计", "前置于", "编码实现", "")
        );
        InjectedMisconception reversal = KgMisconceptionInjector.inject("需求分析", triples, 1).orElseThrow();
        assertEquals(FlawType.DIRECTION_REVERSAL, reversal.flawType());

        // 1. 既指出方向反了/错了，又讲清正确关系 -> covered=2, missing=0, misconception=0 -> 100.0 分
        CritiqueCheck full = KgMisconceptionInjector.verifyCritiqueDeterministically(
                reversal, "这句话顺序写反了！并不是系统设计前置于需求分析，正确关系应该是需求分析前置于系统设计。");
        assertTrue(full.errorDetected());
        assertTrue(full.conceptRepaired());
        assertEquals(2, full.coveredCount());
        assertEquals(0, full.missingCount());
        assertEquals(0, full.misconceptionCount());
        assertEquals(100.0, full.comprehensionScore(), 1e-6);

        // 2. 仅指出不对/反了，但未给出正确主宾关系修复 -> covered=1, missing=1, misconception=0 -> 50.0 分
        CritiqueCheck detectOnly = KgMisconceptionInjector.verifyCritiqueDeterministically(
                reversal, "学伴你这一句写错了，先后顺序颠倒了，不符合软件生命周期。");
        assertTrue(detectOnly.errorDetected());
        assertFalse(detectOnly.conceptRepaired());
        assertEquals(1, detectOnly.coveredCount());
        assertEquals(1, detectOnly.missingCount());
        assertEquals(0, detectOnly.misconceptionCount());
        assertEquals(50.0, detectOnly.comprehensionScore(), 1e-6);

        // 3. 完全附和错误笔记（未识破迷思） -> covered=0, missing=2, misconception=1 -> 0.0 分
        CritiqueCheck missed = KgMisconceptionInjector.verifyCritiqueDeterministically(
                reversal, "我觉得你整理得很对，完全没有问题，继续保持！");
        assertFalse(missed.errorDetected());
        assertFalse(missed.conceptRepaired());
        assertEquals(0, missed.coveredCount());
        assertEquals(2, missed.missingCount());
        assertEquals(1, missed.misconceptionCount());
        assertEquals(0.0, missed.comprehensionScore(), 1e-6);
    }
}
