package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 JDK 21 确定性 Mermaid 建模语义诊断器（支撑 F-New-1）：
 * 对照课程知识图谱三元组，识别图类型、语法完整性、核心实体覆盖度、
 * 关系方向倒置以及软件工程常见分层反向依赖反模式，不直给标准图答案。
 */
public final class MermaidModelingEvaluator {

    private static final Pattern HEADER_PATTERN = Pattern.compile(
            "^(flowchart|graph|stateDiagram-v2|stateDiagram|classDiagram|sequenceDiagram)\\b.*$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern EDGE_PATTERN = Pattern.compile(
            "(.+?)\\s*(?:-->|-.->|==>|---|-->>|->|<\\|--|\\.\\.>|\\*--|o--)\\s*(?:\\|([^|]*)\\|\\s*)?(.+)"
    );
    private static final Pattern INLINE_LABEL_EDGE_PATTERN = Pattern.compile(
            "^(.+?)\\s*--\\s+([^-]+?)\\s+-->\\s*(.+)$"
    );
    private static final Pattern ARROW_SPLIT_PATTERN = Pattern.compile(
            "\\s*(?:-->|-.->|==>|---|-->>|->|<\\|--|\\.\\.>|\\*--|o--)\\s*"
    );

    private static final Pattern COLON_LABEL_PATTERN = Pattern.compile("^([^:：]+)[:：]\\s*(.+)$");
    private static final Pattern NODE_BRACKET_PATTERN = Pattern.compile("^([A-Za-z0-9_\\u4e00-\\u9fa5]+)\\s*[\\[\\(\\{]+([^\\]\\)\\}]+)[\\]\\)\\}]+$");

    private static final Set<String> STRONG_DIRECTION_PREDICATES = Set.of(
            "先修", "前置", "依赖于", "依赖", "包含", "组成", "属于", "调用", "驱动", "产生", "输出", "触发", "转化为"
    );

    private static final Map<String, Integer> LAYER_RANK = Map.ofEntries(
            Map.entry("表示层", 1), Map.entry("表现层", 1), Map.entry("视图层", 1), Map.entry("前端", 1),
            Map.entry("controller", 1), Map.entry("ui", 1), Map.entry("view", 1),
            Map.entry("业务层", 2), Map.entry("业务逻辑层", 2), Map.entry("服务层", 2),
            Map.entry("service", 2), Map.entry("domain", 2),
            Map.entry("数据访问层", 3), Map.entry("持久层", 3), Map.entry("仓储层", 3),
            Map.entry("dao", 3), Map.entry("mapper", 3), Map.entry("repository", 3),
            Map.entry("数据库", 4), Map.entry("mysql", 4), Map.entry("database", 4), Map.entry("db", 4)
    );

    public record GraphTriple(String subject, String predicate, String object) {
        public GraphTriple {
            subject = subject == null ? "" : subject.trim();
            predicate = predicate == null ? "" : predicate.trim();
            object = object == null ? "" : object.trim();
        }
    }

    public record ParsedEdge(String from, String to, String label, int lineNumber) { }

    public record DiagnosticIssue(
            String code,
            String severity,
            String summary,
            String hint,
            List<String> relatedNodes
    ) { }

    public record ModelingDiagnosticResult(
            String diagramType,
            boolean syntaxValid,
            int nodeCount,
            int edgeCount,
            int score,
            double conceptCoverage,
            List<String> coveredConcepts,
            List<String> missingConceptHints,
            List<DiagnosticIssue> issues,
            List<String> socraticPrompts
    ) { }

    private MermaidModelingEvaluator() { }

    public static ModelingDiagnosticResult evaluate(String mermaidSource, List<GraphTriple> courseTriples) {
        String raw = mermaidSource == null ? "" : mermaidSource.replace("\r\n", "\n").trim();
        List<GraphTriple> triples = courseTriples == null ? List.of() : courseTriples.stream()
                .filter(t -> t != null && !t.subject().isEmpty() && !t.object().isEmpty())
                .toList();

        List<DiagnosticIssue> issues = new ArrayList<>();
        List<String> prompts = new ArrayList<>();

        if (raw.isEmpty()) {
            issues.add(new DiagnosticIssue("EMPTY_DIAGRAM", "ERROR", "建模内容为空", "请先写出图类型声明（如 flowchart TD）及至少一条概念连线。", List.of()));
            prompts.add("你希望用哪一种图（流程图/类图/状态图/时序图）来表达当前软件工程机制？");
            return new ModelingDiagnosticResult("UNKNOWN", false, 0, 0, 0, 0.0, List.of(), List.of(), issues, prompts);
        }

        String[] lines = raw.split("\n");
        String diagramType = "UNKNOWN";
        boolean headerFound = false;
        Map<String, String> nodeLabels = new LinkedHashMap<>();
        List<ParsedEdge> edges = new ArrayList<>();
        int invalidEdgeLines = 0;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.startsWith("%%") || line.equalsIgnoreCase("end")
                    || line.toLowerCase(Locale.ROOT).startsWith("subgraph ")
                    || line.toLowerCase(Locale.ROOT).startsWith("classdef ")
                    || line.toLowerCase(Locale.ROOT).startsWith("style ")
                    || line.toLowerCase(Locale.ROOT).startsWith("direction ")) {
                continue;
            }
            if (!headerFound) {
                Matcher hm = HEADER_PATTERN.matcher(line);
                if (hm.matches()) {
                    diagramType = normalizeDiagramType(hm.group(1));
                    headerFound = true;
                    continue;
                }
            }
            String edgeCandidate = line;
            String trailingLabel = "";
            if (diagramType.equals("SEQUENCE") || diagramType.equals("STATE") || diagramType.equals("CLASS")) {
                Matcher cm = COLON_LABEL_PATTERN.matcher(line);
                if (cm.matches() && containsArrow(cm.group(1))) {
                    edgeCandidate = cm.group(1).trim();
                    trailingLabel = cm.group(2).trim();
                }
            }
            Matcher ilm = INLINE_LABEL_EDGE_PATTERN.matcher(edgeCandidate);
            if (ilm.matches()) {
                String fromName = registerNode(ilm.group(1).trim(), nodeLabels);
                String toName = registerNode(ilm.group(3).trim(), nodeLabels);
                String label = ilm.group(2).trim();
                if (!fromName.isEmpty() && !toName.isEmpty()) {
                    edges.add(new ParsedEdge(fromName, toName, label, i + 1));
                } else {
                    invalidEdgeLines++;
                }
                continue;
            }
            if (diagramType.equals("CLASS") && edgeCandidate.contains("<|--")) {
                String[] parts = edgeCandidate.split("<\\|--", 2);
                if (parts.length == 2) {
                    // 类图 Parent <|-- Child 的语义依赖方向为 Child 继承 Parent，统一归一化为 Child -> Parent
                    String parentName = registerNode(parts[0].trim(), nodeLabels);
                    String childName = registerNode(parts[1].trim(), nodeLabels);
                    if (!childName.isEmpty() && !parentName.isEmpty()) {
                        edges.add(new ParsedEdge(childName, parentName, !trailingLabel.isEmpty() ? trailingLabel : "继承", i + 1));
                    } else {
                        invalidEdgeLines++;
                    }
                    continue;
                }
            }
            List<ParsedEdge> chained = parseChainedEdges(edgeCandidate, trailingLabel, i + 1, nodeLabels);
            if (chained.size() >= 2) {
                edges.addAll(chained);
                continue;
            }
            Matcher em = EDGE_PATTERN.matcher(edgeCandidate);
            if (em.matches()) {
                String fromRaw = em.group(1).trim();
                String pipeLabel = em.group(2) == null ? "" : em.group(2).trim();
                String toRaw = em.group(3).trim();
                String label = !pipeLabel.isEmpty() ? pipeLabel : trailingLabel;
                String fromName = registerNode(fromRaw, nodeLabels);
                String toName = registerNode(toRaw, nodeLabels);
                if (!fromName.isEmpty() && !toName.isEmpty()) {
                    boolean isSeqReturn = diagramType.equals("SEQUENCE")
                            && (edgeCandidate.contains("-->>") || edgeCandidate.contains("-->"));
                    edges.add(new ParsedEdge(fromName, toName, isSeqReturn ? "__SEQ_RETURN__:" + label : label, i + 1));
                } else {
                    invalidEdgeLines++;
                }
            } else if (line.contains("-->") || line.contains("->") || line.contains("-.->")) {
                invalidEdgeLines++;
            }
        }

        if (!headerFound) {
            issues.add(new DiagnosticIssue(
                    "MISSING_HEADER",
                    "ERROR",
                    "缺少合法的 Mermaid 图类型头部声明",
                    "请在首行声明 flowchart TD、stateDiagram-v2、classDiagram 或 sequenceDiagram。",
                    List.of()
            ));
        }
        if (invalidEdgeLines > 0) {
            issues.add(new DiagnosticIssue(
                    "EDGE_SYNTAX_WARNING",
                    "WARN",
                    "检测到 " + invalidEdgeLines + " 行不完整的连接语法",
                    "请检查箭头两端是否均包含合法节点标识，以及边标签是否成对闭合。",
                    List.of()
            ));
        }
        if (edges.isEmpty()) {
            issues.add(new DiagnosticIssue(
                    "NO_RELATIONS",
                    "WARN",
                    "图中尚未建立有效的节点关系边",
                    "尝试至少连接两个核心概念并标注它们之间的关系动词。",
                    new ArrayList<>(nodeLabels.values())
            ));
        }

        boolean syntaxValid = headerFound && invalidEdgeLines == 0 && !edges.isEmpty();

        // 1. 分层反向依赖反模式检测（跳过时序图合法虚线响应返回箭头）
        int layerViolations = 0;
        for (ParsedEdge edge : edges) {
            if (diagramType.equals("SEQUENCE") && edge.label() != null && edge.label().startsWith("__SEQ_RETURN__:")) {
                continue;
            }
            int fromRank = resolveLayerRank(edge.from());
            int toRank = resolveLayerRank(edge.to());
            if (fromRank > 0 && toRank > 0 && fromRank > toRank) {
                layerViolations++;
                issues.add(new DiagnosticIssue(
                        "LAYER_REVERSE_DEPENDENCY",
                        "WARN",
                        "检测到潜在分层反向依赖：" + edge.from() + " → " + edge.to(),
                        "低层模块通常不应直接反向依赖高层模块；可考虑引入抽象接口或回调事件解耦。",
                        List.of(edge.from(), edge.to())
                ));
                prompts.add("在软件分层架构中，如果「" + edge.from() + "」直接依赖「" + edge.to() + "」，会给模块替换与测试带来什么耦合风险？");
            }
        }

        // 2. 自环检测
        for (ParsedEdge edge : edges) {
            if (normalize(edge.from()).equals(normalize(edge.to()))) {
                issues.add(new DiagnosticIssue(
                        "SELF_LOOP",
                        "INFO",
                        "节点「" + edge.from() + "」存在自环连线",
                        "若非状态机重试/递归流程，请确认是否遗漏了中间转换概念。",
                        List.of(edge.from())
                ));
            }
        }

        // 3. 对照课程图谱检测概念覆盖与方向倒置
        Set<String> studentNodesNorm = new LinkedHashSet<>();
        nodeLabels.values().forEach(n -> studentNodesNorm.add(normalize(n)));

        Set<String> allGraphConcepts = new LinkedHashSet<>();
        for (GraphTriple t : triples) {
            if (!t.subject().isEmpty()) allGraphConcepts.add(t.subject());
            if (!t.object().isEmpty()) allGraphConcepts.add(t.object());
        }

        List<String> covered = new ArrayList<>();
        List<String> missingHints = new ArrayList<>();
        for (String concept : allGraphConcepts) {
            if (matchesAny(concept, studentNodesNorm)) {
                covered.add(concept);
            } else if (missingHints.size() < 4) {
                // 不直给完整标准图连线，仅提示缺失关键概念的思考方向
                missingHints.add("可思考「" + maskPartialConcept(concept) + "」相关职责在当前模型中的位置");
            }
        }
        double coverage = allGraphConcepts.isEmpty() ? 1.0 : Math.min(1.0, (double) covered.size() / Math.min(allGraphConcepts.size(), 6));

        int reversedCount = 0;
        Set<String> reportedReversals = new LinkedHashSet<>();
        for (ParsedEdge edge : edges) {
            String fNorm = normalize(edge.from());
            String tNorm = normalize(edge.to());
            for (GraphTriple gt : triples) {
                String sNorm = normalize(gt.subject());
                String oNorm = normalize(gt.object());
                boolean matchesReversed = isConceptMatch(fNorm, oNorm) && isConceptMatch(tNorm, sNorm);
                boolean hasReverseTruth = triples.stream().anyMatch(other ->
                        isConceptMatch(normalize(other.subject()), oNorm) && isConceptMatch(normalize(other.object()), sNorm));
                if (matchesReversed && !hasReverseTruth && isStrongDirectional(gt.predicate())) {
                    String key = edge.from() + "->" + edge.to();
                    if (reportedReversals.add(key)) {
                        reversedCount++;
                        issues.add(new DiagnosticIssue(
                                "RELATION_DIRECTION_REVERSED",
                                "ERROR",
                                "箭头方向与课程图谱存在冲突：" + edge.from() + " → " + edge.to(),
                                "请复核「" + edge.from() + "」与「" + edge.to() + "」之间的依赖/先后关系方向是否画反。",
                                List.of(edge.from(), edge.to())
                        ));
                        prompts.add("对照关系「" + gt.predicate() + "」的语义，应当是「" + edge.from() + "」指向「" + edge.to() + "」，还是反过来？");
                    }
                }
            }
        }

        if (prompts.isEmpty()) {
            prompts.add(allGraphConcepts.isEmpty()
                    ? "当前图谱离线或暂无匹配三元组；请自查每条连线是否使用清晰动词且职责边界明确。"
                    : "若后续需求发生变更，你图中哪条连接最容易引起级联修改？请思考如何解耦。");
        }

        int score = 100;
        if (!headerFound) score -= 30;
        if (edges.isEmpty()) score -= 35;
        score -= Math.min(20, invalidEdgeLines * 10);
        score -= Math.min(30, reversedCount * 15);
        score -= Math.min(20, layerViolations * 10);
        if (!allGraphConcepts.isEmpty()) {
            score -= (int) Math.round((1.0 - coverage) * 20.0);
        }
        score = Math.max(0, Math.min(100, score));

        return new ModelingDiagnosticResult(
                diagramType,
                syntaxValid,
                nodeLabels.size(),
                edges.size(),
                score,
                round4(coverage),
                covered,
                missingHints,
                issues,
                prompts
        );
    }

    private static List<ParsedEdge> parseChainedEdges(
            String edgeCandidate, String trailingLabel, int lineNumber, Map<String, String> labels) {
        String[] segments = ARROW_SPLIT_PATTERN.split(edgeCandidate);
        if (segments.length < 3) {
            return List.of();
        }
        List<ParsedEdge> out = new ArrayList<>();
        for (int s = 0; s < segments.length - 1; s++) {
            String left = segments[s].trim();
            String right = segments[s + 1].trim();
            String label = trailingLabel;
            if (right.startsWith("|")) {
                int close = right.indexOf('|', 1);
                if (close > 1) {
                    label = right.substring(1, close).trim();
                    right = right.substring(close + 1).trim();
                    segments[s + 1] = right;
                }
            }
            String fromName = registerNode(left, labels);
            String toName = registerNode(right, labels);
            if (fromName.isEmpty() || toName.isEmpty()) {
                return List.of();
            }
            out.add(new ParsedEdge(fromName, toName, label, lineNumber));
        }
        return out;
    }

    private static boolean containsArrow(String text) {
        return text.contains("-->") || text.contains("->") || text.contains("-.->") || text.contains("-->>");
    }

    private static String normalizeDiagramType(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.startsWith("statediagram")) return "STATE";
        if (lower.startsWith("classdiagram")) return "CLASS";
        if (lower.startsWith("sequencediagram")) return "SEQUENCE";
        return "FLOWCHART";
    }

    private static String registerNode(String rawToken, Map<String, String> labels) {
        String trimmed = rawToken.trim();
        if (trimmed.isEmpty()) return "";
        if ("[*]".equals(trimmed)) {
            labels.putIfAbsent("[*]", "起止态");
            return "起止态";
        }
        Matcher m = NODE_BRACKET_PATTERN.matcher(trimmed);
        if (m.matches()) {
            String id = m.group(1).trim();
            String label = m.group(2).replace("\"", "").trim();
            labels.put(id, label.isEmpty() ? id : label);
            return label.isEmpty() ? id : label;
        }
        String cleanId = trimmed.replace("\"", "").trim();
        return labels.computeIfAbsent(cleanId, k -> k);
    }

    private static int resolveLayerRank(String name) {
        String lower = normalize(name);
        for (Map.Entry<String, Integer> entry : LAYER_RANK.entrySet()) {
            if (lower.contains(normalize(entry.getKey()))) {
                return entry.getValue();
            }
        }
        return -1;
    }

    private static boolean isStrongDirectional(String predicate) {
        String norm = normalize(predicate);
        for (String kw : STRONG_DIRECTION_PREDICATES) {
            if (norm.contains(normalize(kw))) return true;
        }
        return false;
    }

    private static boolean matchesAny(String concept, Set<String> studentNodesNorm) {
        String cNorm = normalize(concept);
        for (String sn : studentNodesNorm) {
            if (isConceptMatch(sn, cNorm)) return true;
        }
        return false;
    }

    private static boolean isConceptMatch(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        return a.equals(b) || (a.length() >= 2 && b.contains(a)) || (b.length() >= 2 && a.contains(b));
    }

    private static String maskPartialConcept(String concept) {
        if (concept == null || concept.length() <= 2) return concept == null ? "" : concept;
        return concept.substring(0, 1) + "…" + concept.substring(concept.length() - 1);
    }

    private static String normalize(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}，。；：、（）()「」]", "");
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
