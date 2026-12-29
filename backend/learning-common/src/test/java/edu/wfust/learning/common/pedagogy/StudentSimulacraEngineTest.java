package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.StudentSimulacraEngine.SimulacraReport;
import edu.wfust.learning.common.pedagogy.StudentSimulacraEngine.StrategyArmSummary;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class StudentSimulacraEngineTest {

    @Test
    void producesReproducibleThreeArmSimulationAndBooktabsLatexTable() {
        Instant ts = Instant.parse("2026-12-29T12:00:00Z");
        SimulacraReport r1 = StudentSimulacraEngine.runSimulation(StudentSimulacraEngine.DEFAULT_PERSONAS, ts);
        SimulacraReport r2 = StudentSimulacraEngine.runSimulation(StudentSimulacraEngine.DEFAULT_PERSONAS, ts);

        assertThat(r1.personaCount()).isEqualTo(4);
        assertThat(r1.matrix()).hasSize(12);
        assertThat(r1.totalSimulatedTurns()).isEqualTo(48);
        assertThat(r1.armSummaries()).hasSize(3);
        assertThat(r1.latexTable()).isEqualTo(r2.latexTable());
        assertThat(r1.latexTable()).contains("\\toprule", "\\midrule", "\\bottomrule");
        assertThat(r1.boundaryNote()).contains("不替代真人受试者随机对照实验结论");

        StrategyArmSummary direct = r1.armSummaries().get(0);
        StrategyArmSummary fixed = r1.armSummaries().get(1);
        StrategyArmSummary eapd = r1.armSummaries().get(2);
        assertThat(eapd.avgDeltaUnderstanding()).isGreaterThan(direct.avgDeltaUnderstanding());
        assertThat(eapd.overloadRate()).isLessThanOrEqualTo(fixed.overloadRate());
        assertThat(eapd.misconceptionRepairRate()).isEqualTo(1.0);
    }
}
