package edu.wfust.learning.platform.evaluation;

import edu.wfust.learning.platform.mapper.EvaluationMapper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * IE-STAT 统计学黄金算例（Golden Test Vectors）与数值边界测试。
 */
class EvaluationInferenceEngineTest {

    @Test
    void matchesGoldenVectorsForPaasEfficiencyGermaneRatioAndOrderBalance() {
        List<EvaluationStatistics.Row> rows = List.of(
                new EvaluationStatistics.Row(1L, "A", "T1", "A→B", 120, 8, 50.0, 60.0, null, 3, 2, 5),
                new EvaluationStatistics.Row(2L, "A", "T1", "B→A", 110, 6, 55.0, 70.0, null, 2, 2, 6),
                new EvaluationStatistics.Row(3L, "B", "T1", "A→B", 90, 4, 52.0, 80.0, null, 2, 1, 5),
                new EvaluationStatistics.Row(4L, "B", "T1", "B→A", 80, 2, 54.0, 90.0, null, 3, 1, 4)
        );
        var pts = EvaluationStatistics.computeEfficiencyPoints(rows);
        assertThat(pts.get(0).instructionalEfficiency()).isCloseTo(-1.6432, within(0.001));
        assertThat(pts.get(3).instructionalEfficiency()).isCloseTo(1.6432, within(0.001));
        assertThat(pts.get(0).germaneLoadRatio()).isCloseTo(0.5000, within(0.0005));
        assertThat(pts.get(1).germaneLoadRatio()).isCloseTo(0.6000, within(0.0005));

        var sumA = EvaluationStatistics.summarize("A", rows);
        var sumB = EvaluationStatistics.summarize("B", rows);
        assertThat(sumA.meanInstructionalEfficiency()).isCloseTo(-1.0954, within(0.001));
        assertThat(sumB.meanInstructionalEfficiency()).isCloseTo(1.0954, within(0.001));
        assertThat(sumA.meanGermaneLoadRatio()).isCloseTo(0.5500, within(0.001));
        assertThat(sumA.orderABCount()).isEqualTo(1);
        assertThat(sumA.orderBACount()).isEqualTo(1);
        assertThat(sumA.orderBalanceStatus()).isEqualTo("BALANCED");

        assertThat(EvaluationStatistics.resolveOrderBalanceStatus(4, 1)).isEqualTo("IMBALANCED");
        assertThat(EvaluationStatistics.resolveOrderBalanceStatus(0, 0)).isEqualTo("UNASSIGNED");
    }

    @Test
    void matchesGoldenVectorsForMannWhitneyUntiedTiedCliffsDeltaAndHedgesG() {
        // 无并列: A=[1,2,3,4], B=[5,6,7,8]
        var untied = EvaluationInferenceEngine.computeMannWhitney(List.of(1.0, 2.0, 3.0, 4.0), List.of(5.0, 6.0, 7.0, 8.0));
        assertThat(untied.u()).isCloseTo(0.0, within(1e-4));
        assertThat(untied.z()).isCloseTo(2.1651, within(0.001));
        assertThat(untied.pTwoTailed()).isCloseTo(0.0304, within(0.001));
        double d1 = EvaluationInferenceEngine.computeCliffsDelta(List.of(1.0, 2.0, 3.0, 4.0), List.of(5.0, 6.0, 7.0, 8.0));
        assertThat(d1).isCloseTo(-1.0, within(1e-4));
        assertThat(EvaluationInferenceEngine.cliffsMagnitude(d1)).isEqualTo("LARGE");
        double g1 = EvaluationInferenceEngine.computeHedgesG(List.of(1.0, 2.0, 3.0, 4.0), List.of(5.0, 6.0, 7.0, 8.0));
        assertThat(g1).isCloseTo(-2.6942, within(0.002));

        // 含并列秩修正: A=[1,2,2,3], B=[2,3,4,5]
        var tied = EvaluationInferenceEngine.computeMannWhitney(List.of(1.0, 2.0, 2.0, 3.0), List.of(2.0, 3.0, 4.0, 5.0));
        assertThat(tied.u()).isCloseTo(2.5, within(1e-4));
        assertThat(tied.z()).isCloseTo(1.4884, within(0.001));
        assertThat(tied.pTwoTailed()).isCloseTo(0.1367, within(0.001));
        double d2 = EvaluationInferenceEngine.computeCliffsDelta(List.of(1.0, 2.0, 2.0, 3.0), List.of(2.0, 3.0, 4.0, 5.0));
        assertThat(d2).isCloseTo(-0.6875, within(0.001));
    }

    @Test
    void matchesGoldenVectorForPairedWilcoxonWithZeroDifferenceStripped() {
        // 7 对同用户跨条件样本，d = [0, 2, 4, 6, 8, 10, 12] -> 剔除 0 后 m=6, W=0, p≈0.0360
        List<EvaluationStatistics.Row> rows = List.of(
                new EvaluationStatistics.Row(1L, "A", "T", "A→B", 100, 5, 50.0, 70.0, null),
                new EvaluationStatistics.Row(1L, "B", "T", "B→A", 90, 5, 50.0, 70.0, null),
                new EvaluationStatistics.Row(2L, "A", "T", "A→B", 100, 5, 50.0, 72.0, null),
                new EvaluationStatistics.Row(2L, "B", "T", "B→A", 90, 5, 50.0, 70.0, null),
                new EvaluationStatistics.Row(3L, "A", "T", "A→B", 100, 5, 50.0, 74.0, null),
                new EvaluationStatistics.Row(3L, "B", "T", "B→A", 90, 5, 50.0, 70.0, null),
                new EvaluationStatistics.Row(4L, "A", "T", "A→B", 100, 5, 50.0, 76.0, null),
                new EvaluationStatistics.Row(4L, "B", "T", "B→A", 90, 5, 50.0, 70.0, null),
                new EvaluationStatistics.Row(5L, "A", "T", "A→B", 100, 5, 50.0, 78.0, null),
                new EvaluationStatistics.Row(5L, "B", "T", "B→A", 90, 5, 50.0, 70.0, null),
                new EvaluationStatistics.Row(6L, "A", "T", "A→B", 100, 5, 50.0, 80.0, null),
                new EvaluationStatistics.Row(6L, "B", "T", "B→A", 90, 5, 50.0, 70.0, null),
                new EvaluationStatistics.Row(7L, "A", "T", "A→B", 100, 5, 50.0, 82.0, null),
                new EvaluationStatistics.Row(7L, "B", "T", "B→A", 90, 5, 50.0, 70.0, null)
        );
        var report = EvaluationInferenceEngine.compare("A", "B", rows);
        assertThat(report.pairedParticipants()).isEqualTo(7);
        var postMetric = report.metrics().stream()
                .filter(m -> "postScore".equals(m.metricKey())).findFirst().orElseThrow();
        assertThat(postMetric.pairedN()).isEqualTo(7);
        assertThat(postMetric.wilcoxonW()).isCloseTo(0.0, within(1e-4));
        assertThat(postMetric.wilcoxonPValue()).isCloseTo(0.0360, within(0.001));
    }

    @Test
    void guardsZeroVarianceSmallSampleWithoutNanOrInfinityAndNeutralizesCsvFormulaInjection() {
        // SD == 0 全同值
        List<EvaluationStatistics.Row> zeroVar = List.of(
                new EvaluationStatistics.Row(1L, "A", "T", "A→B", 100, 5, 80.0, 80.0, null),
                new EvaluationStatistics.Row(2L, "A", "T", "A→B", 100, 5, 80.0, 80.0, null),
                new EvaluationStatistics.Row(3L, "A", "T", "A→B", 100, 5, 80.0, 80.0, null),
                new EvaluationStatistics.Row(4L, "B", "T", "B→A", 100, 5, 80.0, 80.0, null),
                new EvaluationStatistics.Row(5L, "B", "T", "B→A", 100, 5, 80.0, 80.0, null),
                new EvaluationStatistics.Row(6L, "B", "T", "B→A", 100, 5, 80.0, 80.0, null)
        );
        var zvReport = EvaluationInferenceEngine.compare("A", "B", zeroVar);
        var post = zvReport.metrics().stream().filter(m -> "postScore".equals(m.metricKey())).findFirst().orElseThrow();
        assertThat(post.mannWhitneyPValue()).isEqualTo(1.0);
        assertThat(post.cliffsDelta()).isZero();
        assertThat(post.hedgesG()).isNull();
        var eff = zvReport.metrics().stream().filter(m -> "instructionalEfficiency".equals(m.metricKey())).findFirst().orElseThrow();
        assertThat(eff.status()).isEqualTo("INSUFFICIENT_SAMPLE");
        assertThat(zvReport.toString()).doesNotContain("NaN", "Infinity");

        // n < 3 小样本
        List<EvaluationStatistics.Row> tiny = List.of(
                new EvaluationStatistics.Row(1L, "A", "T", "A→B", 100, 5, 60.0, 70.0, null),
                new EvaluationStatistics.Row(2L, "B", "T", "B→A", 90, 4, 60.0, 80.0, null)
        );
        var tinyReport = EvaluationInferenceEngine.compare("A", "B", tiny);
        assertThat(tinyReport.metrics()).allSatisfy(m -> {
            assertThat(m.status()).isEqualTo("INSUFFICIENT_SAMPLE");
            assertThat(m.mannWhitneyPValue()).isNull();
            assertThat(m.hedgesG()).isNull();
        });

        // CSV 公式注入防御与无 userId/自由文本
        EvaluationMapper mapper = mock(EvaluationMapper.class);
        when(mapper.completedRows(null)).thenReturn(List.of(
                new EvaluationMapper.DetailRow(99L, "A", "=SUM(A1:A2)", "A→B", 100, 8, 50.0, 60.0, null, true, "[CL3D:ICL=3,ECL=6,GCL=4] 秘密笔记"),
                new EvaluationMapper.DetailRow(100L, "B", "+CMD", "B→A", 90, 3, 50.0, 90.0, null, true, "[CL3D:ICL=2,ECL=2,GCL=6] 私密内容")
        ));
        EvaluationService service = new EvaluationService(mapper, JsonMapper.builder().build(), Clock.fixed(Instant.parse("2026-12-23T00:00:00Z"), ZoneOffset.UTC));
        String csv = service.exportAnonymized(null);
        assertThat(csv)
                .contains("'=SUM(A1:A2)", "'+CMD")
                .doesNotContain("秘密笔记", "私密内容", "userId", "99", "NaN", "Infinity")
                .contains("zPerformance,zEffort,instructionalEfficiency,germaneLoadRatio");
    }
}
