package edu.wfust.learning.common.pedagogy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 纯 JDK 21 学生自建概念图与课程标准图谱双对齐评估器（参考 AIED / LAK Concept Map Assessment 与 arXiv:2509.14554）。
 * 从「结构拓扑分型（ISOLATED / CHAIN / SPOKE / NETWORK）」与「命题边级双对齐（正确 / 逆边 / 关系偏差 / 冗余误连 / 漏建核心边）」
 * 两个维度提供透明、确定性、零答案泄露的结构理解反馈。
 */
public final class ConceptMapAlignmentEvaluator {

    private static final List<Set<String>> RELATION_SYNONYM_GROUPS = List.of(
            Set.of("前置于", "先修", "前置", "先于", "先导于", "依赖于", "依赖", "需要"),
            Set.of("包含", "包括", "组成", "构成", "涵盖", "细分为"),
            Set.of("属于", "是一种", "归属于", "源自", "派生自"),
            Set.of("用于", "应用于", "支持", "实现", "解决", "产出", "生成", "输出", "验证"),
            Set.of("区别于", "对比", "互斥", "不同于")
    );

    private ConceptMapAlignmentEvaluator() {
    }

    public enum TopologyType {
        ISOLATED("孤立碎片型", "概念间尚未建立有效联系，建议先补齐核心概念的先修或包含关系。"),
        CHAIN("线性链状型", "知识组织偏单线串联，建议尝试补充跨环节的横向关联以增强迁移能力。"),
        SPOKE("中心辐射型", "以单一核心概念为中心发散，建议补齐外围概念之间的内在依赖联系。"),
        NETWORK("网状整合型", "形成多路径与交叉连接的结构化网络，知识整合深度较强。");

        private final String label;
        private final String description;

        TopologyType(String label, String description) {
            this.label = label;
            this.description = description;
        }

        public String label() {
            return label;
        }

        public String description() {
            return description;
        }
    }

    public record ReferenceEdge(String subject, String predicate, String object) {
        public ReferenceEdge {
            subject = subject == null ? "" : subject.strip();
            predicate = predicate == null ? "" : predicate.strip();
            object = object == null ? "" : object.strip();
        }
    }

    public record StudentEdge(String source, String relation, String target) {
        public StudentEdge {
            source = source == null ? "" : source.strip();
            relation = relation == null ? "" : relation.strip();
            target = target == null ? "" : target.strip();
        }
    }

    public record EdgeVerdict(
            String source,
            String relation,
            String target,
            String status,
            String suggestion
    ) {
    }

    public record ConceptMapEvaluation(
            String topologyType,
            String topologyLabel,
            String topologyDescription,
            double connectivityRatio,
            double avgDegree,
            int crossLinkCount,
            int alignmentScore,
            int matchedCount,
            int reversedCount,
            int relationMismatchCount,
            int extraneousCount,
            int missingCount,
            List<EdgeVerdict> edgeVerdicts,
            List<ReferenceEdge> missingKeyEdges,
            String summaryFeedback
    ) {
    }

    public static ConceptMapEvaluation evaluate(
            List<String> conceptNodes,
            List<StudentEdge> rawStudentEdges,
            List<ReferenceEdge> rawReferenceEdges
    ) {
        Set<String> nodeSet = new LinkedHashSet<>();
        if (conceptNodes != null) {
            for (String n : conceptNodes) {
                if (n != null && !n.isBlank()) {
                    nodeSet.add(n.strip());
                }
            }
        }
        List<StudentEdge> studentEdges = cleanStudentEdges(rawStudentEdges);
        for (StudentEdge e : studentEdges) {
            nodeSet.add(e.source());
            nodeSet.add(e.target());
        }
        List<ReferenceEdge> referenceEdges = cleanReferenceEdges(rawReferenceEdges);

        // 1) 结构拓扑分型
        TopologyMetrics topo = analyzeTopology(nodeSet, studentEdges);

        // 2) 命题边级双对齐
        Set<Integer> matchedRefIndices = new HashSet<>();
        List<EdgeVerdict> verdicts = new ArrayList<>();
        int matched = 0;
        int reversed = 0;
        int relationMismatch = 0;
        int extraneous = 0;

        for (StudentEdge se : studentEdges) {
            String sNorm = norm(se.source());
            String tNorm = norm(se.target());
            String rNorm = norm(se.relation());

            int exactIdx = -1;
            int relMismatchIdx = -1;
            int reversedIdx = -1;

            for (int i = 0; i < referenceEdges.size(); i++) {
                ReferenceEdge ref = referenceEdges.get(i);
                String rs = norm(ref.subject());
                String ro = norm(ref.object());
                String rp = norm(ref.predicate());
                if (sNorm.equals(rs) && tNorm.equals(ro)) {
                    if (relationsCompatible(rNorm, rp)) {
                        exactIdx = i;
                        break;
                    } else if (relMismatchIdx < 0) {
                        relMismatchIdx = i;
                    }
                } else if (sNorm.equals(ro) && tNorm.equals(rs)) {
                    if (reversedIdx < 0) {
                        reversedIdx = i;
                    }
                }
            }

            if (exactIdx >= 0) {
                matchedRefIndices.add(exactIdx);
                matched++;
                verdicts.add(new EdgeVerdict(se.source(), se.relation(), se.target(), "MATCHED",
                        "关系方向与语义均与课程图谱一致。"));
            } else if (reversedIdx >= 0) {
                ReferenceEdge ref = referenceEdges.get(reversedIdx);
                reversed++;
                verdicts.add(new EdgeVerdict(se.source(), se.relation(), se.target(), "REVERSED_DIRECTION",
                        "方向可能写反了，课程图谱中更准确的指向为「" + ref.subject() + "」→「" + ref.object() + "」（" + ref.predicate() + "）。"));
            } else if (relMismatchIdx >= 0) {
                ReferenceEdge ref = referenceEdges.get(relMismatchIdx);
                matchedRefIndices.add(relMismatchIdx);
                relationMismatch++;
                verdicts.add(new EdgeVerdict(se.source(), se.relation(), se.target(), "RELATION_MISMATCH",
                        "两个概念确实相关，但关系标签建议调整为「" + ref.predicate() + "」。"));
            } else {
                extraneous++;
                verdicts.add(new EdgeVerdict(se.source(), se.relation(), se.target(), "EXTRANEOUS_OR_WRONG",
                        "当前课程参考子图中未收录该直接关系，请核对概念归属与适用条件。"));
            }
        }

        List<ReferenceEdge> missing = new ArrayList<>();
        for (int i = 0; i < referenceEdges.size(); i++) {
            if (!matchedRefIndices.contains(i) && missing.size() < 6) {
                missing.add(referenceEdges.get(i));
            }
        }
        int totalMissing = Math.max(0, referenceEdges.size() - matchedRefIndices.size());

        // 3) 综合对齐分：召回 55% + 精确 25% + 拓扑整合 20%
        double recall = referenceEdges.isEmpty() ? 0.0 : (matched + 0.5 * relationMismatch) / referenceEdges.size();
        double precision = studentEdges.isEmpty() ? 0.0 : (matched + 0.5 * relationMismatch) / studentEdges.size();
        double topoBonus = switch (topo.type()) {
            case NETWORK -> 1.0;
            case SPOKE -> 0.65;
            case CHAIN -> 0.55;
            case ISOLATED -> studentEdges.isEmpty() ? 0.0 : 0.25;
        };
        int score = (int) Math.round(Math.max(0.0, Math.min(100.0,
                (0.55 * recall + 0.25 * precision + 0.20 * topoBonus) * 100.0)));

        String feedback = buildSummaryFeedback(topo.type(), matched, reversed, relationMismatch, totalMissing, score);

        return new ConceptMapEvaluation(
                topo.type().name(),
                topo.type().label(),
                topo.type().description(),
                round2(topo.connectivityRatio()),
                round2(topo.avgDegree()),
                topo.crossLinkCount(),
                score,
                matched,
                reversed,
                relationMismatch,
                extraneous,
                totalMissing,
                List.copyOf(verdicts),
                List.copyOf(missing),
                feedback
        );
    }

    private record TopologyMetrics(
            TopologyType type,
            double connectivityRatio,
            double avgDegree,
            int crossLinkCount
    ) {
    }

    private static TopologyMetrics analyzeTopology(Set<String> nodes, List<StudentEdge> edges) {
        int v = nodes.size();
        if (v == 0 || edges.isEmpty()) {
            return new TopologyMetrics(TopologyType.ISOLATED, 0.0, 0.0, 0);
        }
        Map<String, Set<String>> adj = new LinkedHashMap<>();
        for (String n : nodes) {
            adj.put(n, new LinkedHashSet<>());
        }
        Set<String> undirectedEdges = new HashSet<>();
        for (StudentEdge e : edges) {
            String u = e.source();
            String w = e.target();
            if (u.equals(w)) {
                continue;
            }
            adj.computeIfAbsent(u, k -> new LinkedHashSet<>()).add(w);
            adj.computeIfAbsent(w, k -> new LinkedHashSet<>()).add(u);
            String pair = norm(u).compareTo(norm(w)) <= 0 ? (norm(u) + "|" + norm(w)) : (norm(w) + "|" + norm(u));
            undirectedEdges.add(pair);
        }

        int eCount = undirectedEdges.size();
        int components = 0;
        int largestComp = 0;
        Set<String> visited = new HashSet<>();
        for (String node : adj.keySet()) {
            if (visited.contains(node)) {
                continue;
            }
            components++;
            int compSize = 0;
            Deque<String> q = new ArrayDeque<>();
            q.add(node);
            visited.add(node);
            while (!q.isEmpty()) {
                String cur = q.poll();
                compSize++;
                for (String nb : adj.getOrDefault(cur, Set.of())) {
                    if (visited.add(nb)) {
                        q.add(nb);
                    }
                }
            }
            largestComp = Math.max(largestComp, compSize);
        }

        double connectivityRatio = v == 0 ? 0.0 : largestComp / (double) v;
        double avgDegree = v == 0 ? 0.0 : (2.0 * eCount) / v;
        int maxDegree = adj.values().stream().mapToInt(Set::size).max().orElse(0);
        int crossLinks = Math.max(0, eCount - Math.max(0, v - components));

        TopologyType type;
        if (eCount == 0 || (eCount == 1 && v >= 3)) {
            type = TopologyType.ISOLATED;
        } else if (crossLinks >= 1 || (eCount >= v && maxDegree < eCount)) {
            type = TopologyType.NETWORK;
        } else if (maxDegree >= 2 && maxDegree >= eCount - 1) {
            type = TopologyType.SPOKE;
        } else {
            type = TopologyType.CHAIN;
        }
        return new TopologyMetrics(type, connectivityRatio, avgDegree, crossLinks);
    }

    private static boolean relationsCompatible(String r1, String r2) {
        if (r1.isEmpty() || r2.isEmpty()) {
            return false;
        }
        if (r1.equals(r2) || r1.contains(r2) || r2.contains(r1)) {
            return true;
        }
        for (Set<String> group : RELATION_SYNONYM_GROUPS) {
            boolean hit1 = group.stream().anyMatch(g -> r1.contains(norm(g)) || norm(g).contains(r1));
            boolean hit2 = group.stream().anyMatch(g -> r2.contains(norm(g)) || norm(g).contains(r2));
            if (hit1 && hit2) {
                return true;
            }
        }
        return false;
    }

    private static String buildSummaryFeedback(
            TopologyType topo,
            int matched,
            int reversed,
            int relMismatch,
            int missing,
            int score
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("本次自建概念图呈「").append(topo.label()).append("」，综合结构对齐分 ").append(score).append(" 分。");
        sb.append("命中一致关系 ").append(matched).append(" 条");
        if (reversed > 0) {
            sb.append("，发现方向颠倒 ").append(reversed).append(" 条");
        }
        if (relMismatch > 0) {
            sb.append("，关系标签可微调 ").append(relMismatch).append(" 条");
        }
        if (missing > 0) {
            sb.append("，遗漏核心参考边 ").append(missing).append(" 条");
        }
        sb.append("。");
        return sb.toString();
    }

    private static List<StudentEdge> cleanStudentEdges(List<StudentEdge> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Map<String, StudentEdge> dedup = new LinkedHashMap<>();
        for (StudentEdge e : raw) {
            if (e == null || e.source().isEmpty() || e.target().isEmpty() || norm(e.source()).equals(norm(e.target()))) {
                continue;
            }
            String rel = e.relation().isEmpty() ? "相关" : e.relation();
            dedup.putIfAbsent(norm(e.source()) + "|" + norm(rel) + "|" + norm(e.target()),
                    new StudentEdge(e.source(), rel, e.target()));
        }
        return new ArrayList<>(dedup.values());
    }

    private static List<ReferenceEdge> cleanReferenceEdges(List<ReferenceEdge> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Map<String, ReferenceEdge> dedup = new LinkedHashMap<>();
        for (ReferenceEdge e : raw) {
            if (e == null || e.subject().isEmpty() || e.predicate().isEmpty() || e.object().isEmpty()
                    || norm(e.subject()).equals(norm(e.object()))) {
                continue;
            }
            dedup.putIfAbsent(norm(e.subject()) + "|" + norm(e.predicate()) + "|" + norm(e.object()), e);
        }
        return new ArrayList<>(dedup.values());
    }

    private static String norm(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.strip().replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
