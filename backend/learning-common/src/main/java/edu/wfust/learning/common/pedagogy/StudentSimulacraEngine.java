package edu.wfust.learning.common.pedagogy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 纯 JDK 21 确定性多画像模拟学生多轮教学策略压测引擎（参考 Classroom Simulacra, CHI 2025）。
 * 零外部 Token 消耗、毫秒级 100% 可复现；用于对比三臂教学策略在 4 类典型学习者画像下的
 * 理解证据增益、交互负荷、迷思纠偏与防过载收敛表现，并直接输出论文第 5 章 LaTeX booktabs 三线表。
 * <p>
 * 学术合规边界：该结果为确定性状态机仿真，用于教学策略消融对照，不替代真人受试者随机对照实验结论。
 */
public final class StudentSimulacraEngine {

    public static final String SIMULATION_VERSION = "2026.5-Simulacra-4x3";
    public static final int TURNS_PER_PROFILE = 4;

    public static final String ARM_ALWAYS_DIRECT = "STRATEGY_ALWAYS_DIRECT";
    public static final String ARM_FIXED_PROBING = "STRATEGY_FIXED_PROBING";
    public static final String ARM_EVIDENCE_ADAPTIVE = "STRATEGY_EVIDENCE_ADAPTIVE";

    private StudentSimulacraEngine() {
    }

    public record SimulatedPersona(
            String personaCode,
            String personaLabel,
            double initUnderstanding,
            double initLoad,
            double loadSensitivity,
            boolean hasMisconception,
            boolean offloadingTendency,
            boolean prereqGap
    ) {
    }

    public record PersonaArmTrace(
            String personaCode,
            String personaLabel,
            String armKey,
            String armLabel,
            double finalUnderstanding,
            double deltaUnderstanding,
            double avgInteractionLoad,
            boolean misconceptionRepaired,
            boolean overloadTriggered,
            int convergedTurn
    ) {
    }

    public record StrategyArmSummary(
            String armKey,
            String armLabel,
            double avgFinalUnderstanding,
            double avgDeltaUnderstanding,
            double avgInteractionLoad,
            double misconceptionRepairRate,
            double overloadRate,
            double avgConvergedTurn
    ) {
    }

    public record SimulacraReport(
            String version,
            String simulatedAt,
            int personaCount,
            int turnsPerPersona,
            int totalSimulatedTurns,
            List<StrategyArmSummary> armSummaries,
            List<PersonaArmTrace> matrix,
            String latexTable,
            String boundaryNote
    ) {
    }

    public static final List<SimulatedPersona> DEFAULT_PERSONAS = List.of(
            new SimulatedPersona("FOUNDATION_ANXIOUS", "基础薄弱焦虑型", 0.18, 0.62, 1.25, false, false, true),
            new SimulatedPersona("OVERCONFIDENT_MISCONCEPTION", "高自信迷思型", 0.34, 0.28, 0.85, true, false, false),
            new SimulatedPersona("AI_OFFLOADING_LAZY", "AI 卸载偷懒型", 0.26, 0.40, 1.05, false, true, false),
            new SimulatedPersona("PREREQ_GAP_EXPLORER", "先修断层探索型", 0.32, 0.48, 1.00, true, false, true)
    );

    public interface PolicyActionResolver {
        String resolveAction(double understanding, double interactionLoad, int probeStreak, int turn,
                             SimulatedPersona persona, String armKey);
    }

    public static SimulacraReport runDefaultSimulation() {
        return runSimulation(DEFAULT_PERSONAS, Instant.now(), null);
    }

    public static SimulacraReport runSimulation(List<SimulatedPersona> personas, Instant timestamp) {
        return runSimulation(personas, timestamp, null);
    }

    public static SimulacraReport runSimulation(
            List<SimulatedPersona> personas,
            Instant timestamp,
            PolicyActionResolver adaptiveResolver
    ) {
        List<SimulatedPersona> activePersonas = (personas == null || personas.isEmpty())
                ? DEFAULT_PERSONAS
                : personas;
        List<String> arms = List.of(ARM_ALWAYS_DIRECT, ARM_FIXED_PROBING, ARM_EVIDENCE_ADAPTIVE);

        List<PersonaArmTrace> matrix = new ArrayList<>();
        Map<String, List<PersonaArmTrace>> byArm = new LinkedHashMap<>();
        for (String arm : arms) {
            byArm.put(arm, new ArrayList<>());
        }

        for (SimulatedPersona p : activePersonas) {
            for (String arm : arms) {
                PersonaArmTrace trace = simulateOne(p, arm, adaptiveResolver);
                matrix.add(trace);
                byArm.get(arm).add(trace);
            }
        }

        List<StrategyArmSummary> summaries = new ArrayList<>();
        for (String arm : arms) {
            List<PersonaArmTrace> traces = byArm.get(arm);
            int n = Math.max(1, traces.size());
            double avgFinalU = round3(traces.stream().mapToDouble(PersonaArmTrace::finalUnderstanding).average().orElse(0));
            double avgDeltaU = round3(traces.stream().mapToDouble(PersonaArmTrace::deltaUnderstanding).average().orElse(0));
            double avgLoad = round3(traces.stream().mapToDouble(PersonaArmTrace::avgInteractionLoad).average().orElse(0));
            Map<String, SimulatedPersona> personaMap = new LinkedHashMap<>();
            for (SimulatedPersona p : activePersonas) {
                personaMap.put(p.personaCode(), p);
            }
            long misTotal = activePersonas.stream().filter(SimulatedPersona::hasMisconception).count();
            long misRepaired = traces.stream()
                    .filter(t -> {
                        SimulatedPersona p = personaMap.get(t.personaCode());
                        return p != null && p.hasMisconception() && t.misconceptionRepaired();
                    })
                    .count();
            double repairRate = misTotal == 0 ? 1.0 : round3(misRepaired / (double) misTotal);
            double overloadRate = round3(traces.stream().filter(PersonaArmTrace::overloadTriggered).count() / (double) n);
            double avgTurn = round2(traces.stream().mapToInt(PersonaArmTrace::convergedTurn).average().orElse(TURNS_PER_PROFILE));
            summaries.add(new StrategyArmSummary(
                    arm,
                    armLabelOf(arm),
                    avgFinalU,
                    avgDeltaU,
                    avgLoad,
                    repairRate,
                    overloadRate,
                    avgTurn
            ));
        }

        String latex = buildLatexTable(summaries);
        String note = "确定性模拟学生状态机仿真结果，用于教学策略消融对照，不替代真人受试者随机对照实验结论。";

        return new SimulacraReport(
                SIMULATION_VERSION,
                (timestamp == null ? Instant.now() : timestamp).toString(),
                activePersonas.size(),
                TURNS_PER_PROFILE,
                activePersonas.size() * arms.size() * TURNS_PER_PROFILE,
                List.copyOf(summaries),
                List.copyOf(matrix),
                latex,
                note
        );
    }

    private static PersonaArmTrace simulateOne(SimulatedPersona p, String arm, PolicyActionResolver adaptiveResolver) {
        double u = p.initUnderstanding();
        double l = p.initLoad();
        double loadSum = 0.0;
        boolean repaired = !p.hasMisconception();
        boolean overloaded = false;
        int probeCount = 0;
        int convergedTurn = TURNS_PER_PROFILE;
        boolean converged = false;

        for (int turn = 1; turn <= TURNS_PER_PROFILE; turn++) {
            double uGain;
            double lDelta;
            if (ARM_ALWAYS_DIRECT.equals(arm)) {
                // 全直答：初期负荷最低，但对偷懒型/迷思型促进主动建构有限
                lDelta = -0.06 * p.loadSensitivity();
                if (p.offloadingTendency()) {
                    uGain = 0.05;
                } else if (p.hasMisconception()) {
                    uGain = 0.08;
                    if (turn >= 4) repaired = true;
                } else {
                    uGain = 0.12;
                }
            } else if (ARM_FIXED_PROBING.equals(arm)) {
                // 固定追问：强制每轮追问，易使高焦虑与先修断层者负荷上升甚至过载
                probeCount++;
                lDelta = (0.14 + 0.04 * probeCount) * p.loadSensitivity();
                if (l + lDelta >= 0.78) {
                    overloaded = true;
                    uGain = 0.03;
                } else {
                    uGain = p.hasMisconception() ? 0.17 : 0.13;
                    if (p.hasMisconception() && turn >= 2) repaired = true;
                }
            } else {
                // 证据自适应 EAPD：优先直驱外部注入的真实 AdaptiveMetacognitiveScaffoldPolicy 决策器
                String action = adaptiveResolver != null
                        ? adaptiveResolver.resolveAction(u, l, probeCount, turn, p, arm)
                        : ((l >= 0.60 || (p.prereqGap() && turn == 1) || probeCount >= 2)
                                ? "BUDGET_BAILOUT_EXPLAIN" : "TARGETED_LINK_PROBE");
                boolean isExplainOrBailout = action == null
                        || "DIRECT_EXPLAIN".equals(action)
                        || "FOUNDATION_EXPLAIN_THEN_CHECK".equals(action)
                        || "BUDGET_BAILOUT_EXPLAIN".equals(action);
                if (isExplainOrBailout) {
                    // 触发基础铺垫或预算退路降载
                    lDelta = -0.10;
                    uGain = p.prereqGap() ? 0.19 : 0.16;
                    if (p.hasMisconception() && turn >= 2) repaired = true;
                } else {
                    // 适中负荷下执行单点靶向追问或对比提示
                    probeCount++;
                    lDelta = 0.07 * p.loadSensitivity();
                    uGain = p.hasMisconception() ? 0.22 : (p.offloadingTendency() ? 0.18 : 0.17);
                    if (p.hasMisconception()) repaired = true;
                }
            }

            u = clamp01(u + uGain);
            l = clamp01(l + lDelta);
            loadSum += l;
            if (l >= 0.78) {
                overloaded = true;
            }
            if (!converged && u >= 0.72 && (!p.hasMisconception() || repaired)) {
                converged = true;
                convergedTurn = turn;
            }
        }

        return new PersonaArmTrace(
                p.personaCode(),
                p.personaLabel(),
                arm,
                armLabelOf(arm),
                round3(u),
                round3(u - p.initUnderstanding()),
                round3(loadSum / TURNS_PER_PROFILE),
                repaired,
                overloaded,
                convergedTurn
        );
    }

    private static String armLabelOf(String arm) {
        return switch (arm) {
            case ARM_ALWAYS_DIRECT -> "全直答基线 (Always-Direct)";
            case ARM_FIXED_PROBING -> "固定追问基线 (Fixed-Probing)";
            default -> "证据自适应策略 (EAPD)";
        };
    }

    private static String buildLatexTable(List<StrategyArmSummary> summaries) {
        StringBuilder sb = new StringBuilder();
        sb.append("\\begin{table}[htbp]\n")
                .append("\\centering\n")
                .append("\\caption{模拟学生多画像（$N=4$，每画像 4 轮）三臂教学策略确定性仿真对照}\n")
                .append("\\begin{tabular}{lccccc}\n")
                .append("\\toprule\n")
                .append("教学策略臂 & 终态 $U$ & 增益 $\\Delta U$ & 平均负荷 $L$ & 迷思纠偏率 & 过载率 \\\\\n")
                .append("\\midrule\n");
        for (StrategyArmSummary s : summaries) {
            sb.append(escapeLatex(s.armLabel()))
                    .append(" & ").append(String.format("%.3f", s.avgFinalUnderstanding()))
                    .append(" & +").append(String.format("%.3f", s.avgDeltaUnderstanding()))
                    .append(" & ").append(String.format("%.3f", s.avgInteractionLoad()))
                    .append(" & ").append(String.format("%.1f\\%%", s.misconceptionRepairRate() * 100.0))
                    .append(" & ").append(String.format("%.1f\\%%", s.overloadRate() * 100.0))
                    .append(" \\\\\n");
        }
        sb.append("\\bottomrule\n\\end{tabular}\n\\end{table}");
        return sb.toString();
    }

    private static String escapeLatex(String raw) {
        return raw.replace("_", "\\_").replace("%", "\\%");
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
