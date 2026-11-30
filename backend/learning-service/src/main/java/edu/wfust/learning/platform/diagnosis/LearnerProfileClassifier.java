package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.diagnosis.DiagnosisModels.LearnerProfileType;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.NodeState;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.ProfileResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 依据图谱拓扑与多源认知状态判定 6+1 类典型学情画像（对标刘超 2026 表 3）。
 */
public final class LearnerProfileClassifier {
    private static final double THRESHOLD = CognitiveStateCalculator.WEAK_THRESHOLD;

    private LearnerProfileClassifier() { }

    public static ProfileResult classify(List<NodeState> states) {
        if (states == null || states.isEmpty()) {
            return new ProfileResult(
                    LearnerProfileType.COLD_START.name(),
                    LearnerProfileType.COLD_START.label(),
                    LearnerProfileType.COLD_START.defaultDescription(),
                    List.of()
            );
        }

        List<NodeState> measured = states.stream()
                .filter(s -> s.attemptCount() > 0 || s.feynmanScorePercent() != null)
                .toList();
        if (measured.isEmpty()) {
            List<String> starts = states.stream().limit(2).map(NodeState::name).toList();
            return new ProfileResult(
                    LearnerProfileType.COLD_START.name(),
                    LearnerProfileType.COLD_START.label(),
                    "当前课程暂无练习或费曼概念复述记录，建议从基础先修「" + String.join("、", starts) + "」起步。",
                    starts
            );
        }

        Map<Long, NodeState> byId = new LinkedHashMap<>();
        Map<Long, List<Long>> dependents = new HashMap<>();
        for (NodeState s : states) {
            byId.put(s.knowledgePointId(), s);
            dependents.putIfAbsent(s.knowledgePointId(), new ArrayList<>());
        }
        for (NodeState s : states) {
            for (Long preId : s.prerequisiteIds()) {
                dependents.computeIfAbsent(preId, k -> new ArrayList<>()).add(s.knowledgePointId());
            }
        }

        // 1. 基础知识薄弱型（S23）：多个薄弱点共享同一个未达标先修节点（直接或 2 跳内）
        ProfileResult foundationWeak = detectSharedWeakPrerequisite(states, byId);
        if (foundationWeak != null) return foundationWeak;

        // 2. 关键路径薄弱型（S82）：存在 >=3 个节点构成的连续先修链均低于阈值
        ProfileResult criticalChain = detectWeakChain(states, byId);
        if (criticalChain != null) return criticalChain;

        // 3. 单一概念模糊型（S68）：整体达标率较高（>=65%），仅 1-2 个枢纽前置节点严重薄弱（<0.45 且有后继依赖）
        long masteredMeasuredCount = measured.stream().filter(s -> s.theta() >= THRESHOLD).count();
        double passRatio = masteredMeasuredCount / (double) measured.size();
        List<NodeState> fuzzyHubs = states.stream()
                .filter(s -> s.theta() < 0.45 && !dependents.getOrDefault(s.knowledgePointId(), List.of()).isEmpty())
                .filter(s -> s.attemptCount() > 0 || s.feynmanScorePercent() != null)
                .toList();
        if (passRatio >= 0.65 && (fuzzyHubs.size() == 1 || fuzzyHubs.size() == 2)) {
            List<String> names = fuzzyHubs.stream().map(NodeState::name).toList();
            return new ProfileResult(
                    LearnerProfileType.SINGLE_CONCEPT_FUZZY.name(),
                    LearnerProfileType.SINGLE_CONCEPT_FUZZY.label(),
                    "多数知识点已稳固掌握，但核心枢纽概念「" + String.join("、", names) + "」较模糊，需重点突破以免阻塞后续学习。",
                    names
            );
        }

        // 4. 应用迁移不足型（S46）：直接先修均已达标，但当前节点在高难度题目或费曼迁移上仍低于阈值
        List<NodeState> applicationGaps = states.stream()
                .filter(s -> s.weak() && !s.prerequisiteIds().isEmpty())
                .filter(s -> s.prerequisiteIds().stream().allMatch(pid -> {
                    NodeState pre = byId.get(pid);
                    return pre != null && pre.theta() >= THRESHOLD;
                }))
                .filter(s -> s.highDifficultyErrorCount() > 0 || s.feynmanMisconceptionCount() > 0)
                .toList();
        if (!applicationGaps.isEmpty()) {
            List<String> names = applicationGaps.stream().limit(3).map(NodeState::name).toList();
            return new ProfileResult(
                    LearnerProfileType.APPLICATION_GAP.name(),
                    LearnerProfileType.APPLICATION_GAP.label(),
                    "前置概念已达标，但「" + String.join("、", names) + "」在中高难度应用与综合迁移上存在短板，建议强化实战练习。",
                    names
            );
        }

        // 5. 偏科发展型（S35）：不同章节已测知识点均分极差 >= 0.40
        ProfileResult imbalanced = detectChapterImbalance(measured);
        if (imbalanced != null) return imbalanced;

        // 6. 临界达标巩固型（S51）：处于 [0.55, 0.65) 临界区间或出现记忆保持回落风险
        List<NodeState> criticalNodes = states.stream()
                .filter(s -> s.attemptCount() > 0 || s.feynmanScorePercent() != null)
                .filter(s -> (s.theta() >= 0.55 && s.theta() < 0.65)
                        || "FADING".equals(s.reviewUrgency())
                        || "DUE".equals(s.reviewUrgency()))
                .toList();
        if (!criticalNodes.isEmpty()) {
            List<String> names = criticalNodes.stream().limit(3).map(NodeState::name).toList();
            return new ProfileResult(
                    LearnerProfileType.THRESHOLD_CRITICAL.name(),
                    LearnerProfileType.THRESHOLD_CRITICAL.label(),
                    "「" + String.join("、", names) + "」处于 60% 达标临界区间或伴随遗忘回落风险，亟需定期主动回忆巩固。",
                    names
            );
        }

        // 7. 兜底判断：若仍存在薄弱但未构成共享链，按基础知识/应用弱点归因，否则为稳固掌握进阶型
        List<NodeState> remainingWeak = measured.stream().filter(NodeState::weak).toList();
        if (!remainingWeak.isEmpty()) {
            List<String> names = remainingWeak.stream().limit(3).map(NodeState::name).toList();
            return new ProfileResult(
                    LearnerProfileType.FOUNDATION_WEAK.name(),
                    LearnerProfileType.FOUNDATION_WEAK.label(),
                    "「" + String.join("、", names) + "」尚未达到 60% 稳固线，建议结合章节要点与靶向练习逐项巩固。",
                    names
            );
        }

        List<String> highlights = measured.stream().limit(3).map(NodeState::name).toList();
        return new ProfileResult(
                LearnerProfileType.STEADY_MASTERED.name(),
                LearnerProfileType.STEADY_MASTERED.label(),
                LearnerProfileType.STEADY_MASTERED.defaultDescription(),
                highlights
        );
    }

    private static ProfileResult detectSharedWeakPrerequisite(List<NodeState> states, Map<Long, NodeState> byId) {
        Map<Long, List<NodeState>> weakChildrenByPrereq = new LinkedHashMap<>();
        for (NodeState node : states) {
            if (!node.weak()) continue;
            // 统计作为多个薄弱下游“直接共享前置”的未达标基础节点（区分多分支树状前置与单线串联链）
            for (Long pid : node.prerequisiteIds()) {
                NodeState p = byId.get(pid);
                if (p != null && p.weak()) {
                    weakChildrenByPrereq.computeIfAbsent(pid, k -> new ArrayList<>()).add(node);
                }
            }
        }
        for (Map.Entry<Long, List<NodeState>> entry : weakChildrenByPrereq.entrySet()) {
            if (entry.getValue().size() >= 2) {
                NodeState shared = byId.get(entry.getKey());
                List<String> downstream = entry.getValue().stream().limit(2).map(NodeState::name).toList();
                List<String> evidence = new ArrayList<>();
                evidence.add(shared.name());
                evidence.addAll(downstream);
                return new ProfileResult(
                        LearnerProfileType.FOUNDATION_WEAK.name(),
                        LearnerProfileType.FOUNDATION_WEAK.label(),
                        "下游「" + String.join("、", downstream) + "」均未达标，且其共享前置概念「"
                                + shared.name() + "」（" + shared.thetaPercent() + "%）同样薄弱，需优先夯实前置基础。",
                        evidence
                );
            }
        }
        return null;
    }

    private static ProfileResult detectWeakChain(List<NodeState> states, Map<Long, NodeState> byId) {
        Map<Long, List<Long>> longestChainCache = new HashMap<>();
        List<Long> bestChain = List.of();
        for (NodeState node : states) {
            if (!node.weak()) continue;
            List<Long> chain = dfsWeakChain(node.knowledgePointId(), byId, new HashSet<>(), longestChainCache);
            if (chain.size() > bestChain.size()) {
                bestChain = chain;
            }
        }
        if (bestChain.size() >= 3) {
            List<String> names = bestChain.stream().map(id -> byId.get(id).name()).toList();
            return new ProfileResult(
                    LearnerProfileType.CRITICAL_CHAIN_WEAK.name(),
                    LearnerProfileType.CRITICAL_CHAIN_WEAK.label(),
                    "检测到连续薄弱先修链「" + String.join(" → ", names) + "」，建议严格按拓扑顺序由前向后逐步突破。",
                    names
            );
        }
        return null;
    }

    private static List<Long> dfsWeakChain(
            Long nodeId,
            Map<Long, NodeState> byId,
            Set<Long> visiting,
            Map<Long, List<Long>> cache
    ) {
        if (cache.containsKey(nodeId)) return cache.get(nodeId);
        if (!visiting.add(nodeId)) return List.of();
        NodeState node = byId.get(nodeId);
        if (node == null || !node.weak()) {
            visiting.remove(nodeId);
            return List.of();
        }
        List<Long> bestPrefix = List.of();
        for (Long pid : node.prerequisiteIds()) {
            List<Long> prefix = dfsWeakChain(pid, byId, visiting, cache);
            if (prefix.size() > bestPrefix.size()) {
                bestPrefix = prefix;
            }
        }
        visiting.remove(nodeId);
        List<Long> full = new ArrayList<>(bestPrefix);
        full.add(nodeId);
        cache.put(nodeId, full);
        return full;
    }

    private static ProfileResult detectChapterImbalance(List<NodeState> measured) {
        Map<Long, List<NodeState>> byChapter = new LinkedHashMap<>();
        for (NodeState s : measured) {
            if (s.chapterId() == null) continue;
            byChapter.computeIfAbsent(s.chapterId(), k -> new ArrayList<>()).add(s);
        }
        if (byChapter.size() < 2) return null;

        double maxAvg = -1.0;
        double minAvg = 2.0;
        List<NodeState> lowNodes = List.of();
        for (List<NodeState> group : byChapter.values()) {
            double avg = group.stream().mapToDouble(NodeState::theta).average().orElse(0.0);
            if (avg > maxAvg) maxAvg = avg;
            if (avg < minAvg) {
                minAvg = avg;
                lowNodes = group;
            }
        }
        if (maxAvg >= 0.75 && minAvg < 0.40 && (maxAvg - minAvg) >= 0.40) {
            List<String> names = lowNodes.stream().limit(3).map(NodeState::name).toList();
            return new ProfileResult(
                    LearnerProfileType.IMBALANCED_STUDY.name(),
                    LearnerProfileType.IMBALANCED_STUDY.label(),
                    "章节间掌握不均衡（高分章节均分 " + Math.round(maxAvg * 100) + "%，偏弱章节仅 "
                            + Math.round(minAvg * 100) + "%），建议集中补齐「" + String.join("、", names) + "」。",
                    names
            );
        }
        return null;
    }
}
