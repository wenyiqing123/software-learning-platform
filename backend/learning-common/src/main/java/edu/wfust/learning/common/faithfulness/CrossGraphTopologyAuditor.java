package edu.wfust.learning.common.faithfulness;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 纯 JDK 21 跨批次知识图谱拓扑一致性与事后实体规范化审计器
 * （参考 Zhang & Soh, EMNLP 2024 EDC; Pan et al., IEEE TKDE 2024）。
 * 1. 跨图谱先修有向无环图（DAG）有界 BFS 环路检测（同时归一正向“前置于”与逆向“先修/前置知识”）；
 * 2. 跨图谱非对称关系逆边冲突与同主宾极性互斥冲突检测；
 * 3. EDC Post-hoc 存量规范实体同义归并建议（不强制阻断勾选，交由教师一键采纳或保留）。
 */
public final class CrossGraphTopologyAuditor {

    public static final String FLAG_CROSS_GRAPH_PREREQ_CYCLE = "CROSS_GRAPH_PREREQ_CYCLE";
    public static final String FLAG_CROSS_GRAPH_ASYMMETRIC_CONFLICT = "CROSS_GRAPH_ASYMMETRIC_CONFLICT";
    public static final String FLAG_CROSS_GRAPH_OPPOSITE_CONFLICT = "CROSS_GRAPH_OPPOSITE_CONFLICT";
    public static final String FLAG_ENTITY_CANONICAL_SUGGESTION = "ENTITY_CANONICAL_SUGGESTION";

    private static final int MAX_CYCLE_DEPTH = 6;
    private static final int MAX_BFS_VISITED = 500;

    private static final Pattern WHITESPACE_AND_PUNCT = Pattern.compile("[\\s\\-_·•]+");
    private static final Pattern TRAILING_PARENS = Pattern.compile("[（(][^）)]{1,24}[）)]$");

    /** A 前置于 B => 先修依赖有向边 A -> B */
    private static final Set<String> FORWARD_PREREQ_PREDICATES = Set.of(
            "前置于", "先于", "先导于", "是前置知识"
    );

    /** B 先修 A => 先修依赖有向边 A -> B */
    private static final Set<String> INVERSE_PREREQ_PREDICATES = Set.of(
            "先修", "先修课程", "先修知识", "前置知识", "基础是", "依赖于先修"
    );

    private static final Set<String> ASYMMETRIC_PREDICATES = Set.of(
            "前置于", "先于", "先修", "属于", "父节点是"
    );

    private static final List<List<String>> OPPOSITE_PREDICATE_PAIRS = List.of(
            List.of("反映", "不反映"),
            List.of("包含", "不包含"),
            List.of("属于", "不属于"),
            List.of("支持", "不支持"),
            List.of("适用", "不适用"),
            List.of("依赖", "不依赖"),
            List.of("需要", "不需要")
    );

    private static final List<String> GENERIC_ENTITY_SUFFIXES = List.of(
            "框架", "协议", "技术", "概念", "方法", "算法", "模型", "体系", "机制", "组件", "工具"
    );

    private CrossGraphTopologyAuditor() {
    }

    public record CandidateTriple(
            String key,
            String subject,
            String predicate,
            String object
    ) {
        public CandidateTriple {
            key = key == null ? "" : key.strip();
            subject = subject == null ? "" : subject.strip();
            predicate = predicate == null ? "" : predicate.strip();
            object = object == null ? "" : object.strip();
        }
    }

    public record ExistingTriple(
            String subject,
            String predicate,
            String object
    ) {
        public ExistingTriple {
            subject = subject == null ? "" : subject.strip();
            predicate = predicate == null ? "" : predicate.strip();
            object = object == null ? "" : object.strip();
        }
    }

    public record CrossGraphFinding(
            List<String> flags,
            String conflictDetail,
            String canonicalSubjectSuggestion,
            String canonicalObjectSuggestion,
            boolean hasBlockingConflict
    ) {
        public CrossGraphFinding {
            flags = flags == null ? List.of() : List.copyOf(flags);
        }

        public static CrossGraphFinding clean() {
            return new CrossGraphFinding(List.of(), null, null, null, false);
        }
    }

    private record DirectedPrereqEdge(String fromNorm, String toNorm) {
    }

    public static Map<String, CrossGraphFinding> audit(
            List<CandidateTriple> candidates,
            List<ExistingTriple> existingGraph,
            Set<String> existingEntities
    ) {
        if (candidates == null || candidates.isEmpty()) {
            return Map.of();
        }
        List<ExistingTriple> safeExisting = existingGraph == null ? List.of() : existingGraph;
        Set<String> safeEntityPool = new LinkedHashSet<>();
        if (existingEntities != null) {
            for (String e : existingEntities) {
                if (e != null && !e.isBlank()) {
                    safeEntityPool.add(e.strip());
                }
            }
        }
        for (ExistingTriple t : safeExisting) {
            if (t != null) {
                if (!t.subject().isEmpty()) {
                    safeEntityPool.add(t.subject());
                }
                if (!t.object().isEmpty()) {
                    safeEntityPool.add(t.object());
                }
            }
        }

        // 1. 索引存量非对称边、主宾谓词集与归一化先修邻接图
        Set<String> existingExactSigs = new HashSet<>();
        Map<String, Set<String>> existingPredsByPair = new HashMap<>();
        Map<String, Set<String>> prereqAdj = new HashMap<>();
        Map<String, String> displayByNorm = new HashMap<>();

        for (ExistingTriple t : safeExisting) {
            if (t == null || t.subject().isEmpty() || t.predicate().isEmpty() || t.object().isEmpty()) {
                continue;
            }
            String ns = normExact(t.subject());
            String np = t.predicate().strip();
            String no = normExact(t.object());
            if (ns.isEmpty() || no.isEmpty()) {
                continue;
            }
            displayByNorm.putIfAbsent(ns, t.subject());
            displayByNorm.putIfAbsent(no, t.object());
            existingExactSigs.add(ns + "|" + np + "|" + no);
            existingPredsByPair.computeIfAbsent(ns + "|" + no, k -> new HashSet<>()).add(np);

            DirectedPrereqEdge prereq = toDirectedPrereq(ns, np, no);
            if (prereq != null && !prereq.fromNorm().equals(prereq.toNorm())) {
                prereqAdj.computeIfAbsent(prereq.fromNorm(), k -> new LinkedHashSet<>()).add(prereq.toNorm());
            }
        }

        // 将本批次所有候选先修边也并入联合先修图，以便检出“跨存量 + 多条新边”共同闭合的环路
        for (CandidateTriple c : candidates) {
            if (c == null || c.subject().isEmpty() || c.predicate().isEmpty() || c.object().isEmpty()) {
                continue;
            }
            String ns = normExact(c.subject());
            String no = normExact(c.object());
            displayByNorm.putIfAbsent(ns, c.subject());
            displayByNorm.putIfAbsent(no, c.object());
            DirectedPrereqEdge prereq = toDirectedPrereq(ns, c.predicate().strip(), no);
            if (prereq != null && !prereq.fromNorm().equals(prereq.toNorm())) {
                prereqAdj.computeIfAbsent(prereq.fromNorm(), k -> new LinkedHashSet<>()).add(prereq.toNorm());
            }
        }

        // 构建存量实体规范化索引（精确名集合 + 去尾缀核心键 -> 唯一规范实体映射）
        Set<String> exactExistingNames = new HashSet<>(safeEntityPool);
        Map<String, List<String>> stemToCanonicals = buildCanonicalStemIndex(safeEntityPool);

        Map<String, CrossGraphFinding> results = new LinkedHashMap<>();
        for (CandidateTriple c : candidates) {
            if (c == null || c.key().isEmpty()) {
                continue;
            }
            String ns = normExact(c.subject());
            String np = c.predicate().strip();
            String no = normExact(c.object());

            Set<String> flags = new LinkedHashSet<>();
            List<String> details = new ArrayList<>();
            boolean blocking = false;

            // A. 跨图谱非对称逆边冲突：存量已存在 (O, P, S)
            if (!ns.isEmpty() && !no.isEmpty() && !ns.equals(no) && ASYMMETRIC_PREDICATES.contains(np)) {
                if (existingExactSigs.contains(no + "|" + np + "|" + ns)) {
                    flags.add(FLAG_CROSS_GRAPH_ASYMMETRIC_CONFLICT);
                    blocking = true;
                    details.add("与存量图谱逆边冲突：已存在「"
                            + displayByNorm.getOrDefault(no, c.object()) + " — " + np + " → "
                            + displayByNorm.getOrDefault(ns, c.subject()) + "」");
                }
            }

            // B. 跨图谱同主宾极性互斥冲突
            Set<String> existingPreds = existingPredsByPair.getOrDefault(ns + "|" + no, Set.of());
            if (!existingPreds.isEmpty()) {
                for (List<String> pair : OPPOSITE_PREDICATE_PAIRS) {
                    String pos = pair.get(0);
                    String neg = pair.get(1);
                    if (pos.equals(np) && existingPreds.contains(neg)) {
                        flags.add(FLAG_CROSS_GRAPH_OPPOSITE_CONFLICT);
                        blocking = true;
                        details.add("与存量图谱极性互斥：存量已记录「" + c.subject() + " — " + neg + " → " + c.object() + "」");
                    } else if (neg.equals(np) && existingPreds.contains(pos)) {
                        flags.add(FLAG_CROSS_GRAPH_OPPOSITE_CONFLICT);
                        blocking = true;
                        details.add("与存量图谱极性互斥：存量已记录「" + c.subject() + " — " + pos + " → " + c.object() + "」");
                    }
                }
            }

            // C. 跨图谱先修有向无环图（DAG）有界 BFS 环路检测
            DirectedPrereqEdge prereq = toDirectedPrereq(ns, np, no);
            if (prereq != null && !prereq.fromNorm().equals(prereq.toNorm())) {
                List<String> pathBack = findBoundedPath(prereqAdj, prereq.toNorm(), prereq.fromNorm());
                if (!pathBack.isEmpty()) {
                    flags.add(FLAG_CROSS_GRAPH_PREREQ_CYCLE);
                    blocking = true;
                    List<String> readableChain = new ArrayList<>();
                    readableChain.add(displayByNorm.getOrDefault(prereq.fromNorm(), c.subject()));
                    for (String nodeNorm : pathBack) {
                        readableChain.add(displayByNorm.getOrDefault(nodeNorm, nodeNorm));
                    }
                    details.add("跨图谱先修成环：" + String.join(" → ", readableChain));
                }
            }

            // D. EDC 事后同义实体规范化归并建议（非阻断性提示）
            String canonSubj = suggestCanonicalEntity(c.subject(), exactExistingNames, stemToCanonicals);
            String canonObj = suggestCanonicalEntity(c.object(), exactExistingNames, stemToCanonicals);
            if (canonSubj != null || canonObj != null) {
                flags.add(FLAG_ENTITY_CANONICAL_SUGGESTION);
            }

            String mergedDetail = details.isEmpty() ? null : String.join("；", details);
            results.put(c.key(), new CrossGraphFinding(
                    List.copyOf(flags),
                    mergedDetail,
                    canonSubj,
                    canonObj,
                    blocking
            ));
        }
        return Map.copyOf(results);
    }

    private static DirectedPrereqEdge toDirectedPrereq(String normSubject, String predicate, String normObject) {
        if (normSubject.isEmpty() || normObject.isEmpty() || predicate.isEmpty()) {
            return null;
        }
        if (FORWARD_PREREQ_PREDICATES.contains(predicate)) {
            return new DirectedPrereqEdge(normSubject, normObject);
        }
        if (INVERSE_PREREQ_PREDICATES.contains(predicate)) {
            return new DirectedPrereqEdge(normObject, normSubject);
        }
        return null;
    }

    /**
     * 在有向先修图 prereqAdj 中有界搜索从 startNode 回到 targetNode 的最短节点路径（含 startNode 与 targetNode）。
     * 即使图内其它连通分量含历史脏环，visited 集合与 MAX_BFS_VISITED / MAX_CYCLE_DEPTH 均保证 O(1) 上界终止。
     */
    private static List<String> findBoundedPath(
            Map<String, Set<String>> prereqAdj,
            String startNode,
            String targetNode
    ) {
        if (startNode.equals(targetNode)) {
            return List.of(startNode);
        }
        Deque<String> queue = new ArrayDeque<>();
        Map<String, String> parent = new HashMap<>();
        Map<String, Integer> depth = new HashMap<>();

        queue.add(startNode);
        parent.put(startNode, "");
        depth.put(startNode, 1);

        int visitedCount = 0;
        while (!queue.isEmpty() && visitedCount < MAX_BFS_VISITED) {
            String cur = queue.poll();
            visitedCount++;
            int curDepth = depth.getOrDefault(cur, 1);
            if (curDepth > MAX_CYCLE_DEPTH) {
                continue;
            }
            for (String next : prereqAdj.getOrDefault(cur, Set.of())) {
                if (next.equals(targetNode)) {
                    List<String> chain = new ArrayList<>();
                    chain.add(targetNode);
                    String walk = cur;
                    while (walk != null && !walk.isEmpty()) {
                        chain.add(walk);
                        walk = parent.get(walk);
                    }
                    Collections.reverse(chain);
                    return chain;
                }
                if (!parent.containsKey(next) && curDepth < MAX_CYCLE_DEPTH) {
                    parent.put(next, cur);
                    depth.put(next, curDepth + 1);
                    queue.add(next);
                }
            }
        }
        return List.of();
    }

    private static Map<String, List<String>> buildCanonicalStemIndex(Set<String> entityPool) {
        Map<String, List<String>> map = new HashMap<>();
        for (String entity : entityPool) {
            String exactKey = normExact(entity);
            if (!exactKey.isEmpty()) {
                map.computeIfAbsent(exactKey, k -> new ArrayList<>()).add(entity);
            }
            String stemKey = normCanonicalStem(entity);
            if (!stemKey.isEmpty() && stemKey.length() >= 2 && !stemKey.equals(exactKey)) {
                map.computeIfAbsent(stemKey, k -> new ArrayList<>()).add(entity);
            }
        }
        return map;
    }

    private static String suggestCanonicalEntity(
            String rawName,
            Set<String> exactExistingNames,
            Map<String, List<String>> stemToCanonicals
    ) {
        if (rawName == null || rawName.isBlank()) {
            return null;
        }
        String trimmed = rawName.strip();
        if (exactExistingNames.contains(trimmed)) {
            return null;
        }
        // 1. 仅空白/大小写/连字符差异的精确对齐（如 "TCP 协议" -> "TCP协议"）
        String exactNorm = normExact(trimmed);
        List<String> exactHits = stemToCanonicals.get(exactNorm);
        if (exactHits != null && exactHits.size() == 1 && !exactHits.get(0).equals(trimmed)) {
            return exactHits.get(0);
        }
        // 2. 剥离泛化学科后缀/括号注释后的唯一规范核对齐（如 "SpringBoot框架" -> "SpringBoot"）
        String stem = normCanonicalStem(trimmed);
        if (stem.length() >= 2) {
            List<String> stemHits = stemToCanonicals.get(stem);
            if (stemHits != null) {
                Set<String> distinct = new LinkedHashSet<>(stemHits);
                distinct.remove(trimmed);
                if (distinct.size() == 1) {
                    return distinct.iterator().next();
                }
            }
        }
        return null;
    }

    private static String normExact(String raw) {
        if (raw == null) {
            return "";
        }
        return WHITESPACE_AND_PUNCT.matcher(raw.strip().toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private static String normCanonicalStem(String raw) {
        if (raw == null) {
            return "";
        }
        String noParens = TRAILING_PARENS.matcher(raw.strip()).replaceAll("");
        String compact = normExact(noParens);
        for (String suffix : GENERIC_ENTITY_SUFFIXES) {
            if (compact.endsWith(suffix) && compact.length() > suffix.length() + 1) {
                return compact.substring(0, compact.length() - suffix.length());
            }
        }
        return compact;
    }
}
