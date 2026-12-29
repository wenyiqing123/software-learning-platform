package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GoalSkillGapRequest;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GoalSkillGapResponse;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.NodeState;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.SkillGapStep;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * GenMentor 式（WWW 2025）目标导向技能缺口识别与预算收敛冲刺路径规划器。
 * 1) Goal-to-Skill：将学习目标文本或显式知识点集合映射到课程知识 DAG；
 * 2) Skill Gap：沿先修边反向 BFS 回溯前置依赖并扣除已稳固掌握节点；
 * 3) 拓扑排序 + 分钟预算收敛：输出“本轮优先冲刺”与“超预算延伸队列”。
 */
public final class GoalSkillGapPlanner {

    private static final int DEFAULT_BUDGET_MINUTES = 90;

    private GoalSkillGapPlanner() {
    }

    public static GoalSkillGapResponse plan(List<NodeState> states, GoalSkillGapRequest request) {
        int budget = (request == null || request.budgetMinutes() == null)
                ? DEFAULT_BUDGET_MINUTES
                : Math.max(15, Math.min(360, request.budgetMinutes()));
        String goalText = (request == null || request.goalText() == null) ? "" : request.goalText().strip();
        List<Long> explicitIds = (request == null || request.targetKnowledgePointIds() == null)
                ? List.of()
                : request.targetKnowledgePointIds();

        if (states == null || states.isEmpty()) {
            return new GoalSkillGapResponse(
                    goalText, budget, "NO_COURSE_DATA", List.of(),
                    0, 0, 0, 0, 0, 0.0, List.of(), List.of(),
                    "当前课程暂无启用的知识点拓扑数据。"
            );
        }

        Map<Long, NodeState> byId = new LinkedHashMap<>();
        for (NodeState s : states) {
            byId.put(s.knowledgePointId(), s);
        }

        // 1) Goal-to-Skill 映射
        Set<Long> targetIds = new LinkedHashSet<>();
        for (Long id : explicitIds) {
            if (id != null && byId.containsKey(id)) {
                targetIds.add(id);
            }
        }
        String mappingMode = targetIds.isEmpty() ? "KEYWORD_MATCH" : "EXPLICIT_POINTS";
        if (!goalText.isEmpty() && targetIds.size() < 4) {
            List<ScoredNode> keywordMatches = matchByGoalText(states, goalText);
            for (ScoredNode sn : keywordMatches) {
                targetIds.add(sn.node().knowledgePointId());
                if (targetIds.size() >= 4) {
                    break;
                }
            }
            if (!explicitIds.isEmpty() && targetIds.size() > explicitIds.size()) {
                mappingMode = "HYBRID_MATCH";
            }
        }
        if (targetIds.isEmpty()) {
            mappingMode = "FALLBACK_WEAK_HUBS";
            states.stream()
                    .filter(s -> s.weak() || "DUE".equals(s.reviewUrgency()))
                    .sorted(Comparator.comparingDouble(NodeState::theta))
                    .limit(2)
                    .forEach(s -> targetIds.add(s.knowledgePointId()));
            if (targetIds.isEmpty()) {
                states.stream().limit(2).forEach(s -> targetIds.add(s.knowledgePointId()));
            }
        }

        // 2) 反向 BFS 构建目标闭包，区分“已稳固掌握可跳过”与“技能缺口待补齐”
        Set<Long> closureIds = new LinkedHashSet<>(targetIds);
        ArrayDeque<Long> queue = new ArrayDeque<>(targetIds);
        while (!queue.isEmpty()) {
            Long curId = queue.poll();
            NodeState cur = byId.get(curId);
            if (cur == null) {
                continue;
            }
            for (Long pid : cur.prerequisiteIds()) {
                if (byId.containsKey(pid) && closureIds.add(pid)) {
                    queue.add(pid);
                }
            }
        }

        Set<Long> gapIds = new LinkedHashSet<>();
        int masteredSkipCount = 0;
        for (Long id : closureIds) {
            NodeState node = byId.get(id);
            boolean mastered = node.unlockReady() && !node.weak() && !"DUE".equals(node.reviewUrgency());
            if (mastered) {
                masteredSkipCount++;
            } else {
                gapIds.add(id);
            }
        }
        int savedMinutes = masteredSkipCount * 15;
        double readiness = closureIds.isEmpty()
                ? 100.0
                : Math.round((masteredSkipCount * 1000.0) / closureIds.size()) / 10.0;

        // 3) 对缺口诱导子图做 Kahn 拓扑排序
        Map<Long, Integer> inDegree = new HashMap<>();
        Map<Long, List<Long>> adj = new HashMap<>();
        for (Long id : gapIds) {
            inDegree.put(id, 0);
            adj.put(id, new ArrayList<>());
        }
        for (Long id : gapIds) {
            NodeState node = byId.get(id);
            for (Long pid : node.prerequisiteIds()) {
                if (gapIds.contains(pid)) {
                    adj.get(pid).add(id);
                    inDegree.compute(id, (k, v) -> (v == null ? 0 : v) + 1);
                }
            }
        }

        PriorityQueue<Long> ready = new PriorityQueue<>((a, b) -> {
            boolean aPrereq = !targetIds.contains(a);
            boolean bPrereq = !targetIds.contains(b);
            if (aPrereq != bPrereq) {
                return aPrereq ? -1 : 1;
            }
            return Double.compare(byId.get(a).theta(), byId.get(b).theta());
        });
        for (Map.Entry<Long, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                ready.add(entry.getKey());
            }
        }

        List<Long> orderedGap = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        while (!ready.isEmpty()) {
            Long cur = ready.poll();
            if (!visited.add(cur)) {
                continue;
            }
            orderedGap.add(cur);
            for (Long nxt : adj.getOrDefault(cur, List.of())) {
                int left = inDegree.compute(nxt, (k, v) -> Math.max(0, (v == null ? 1 : v) - 1));
                if (left == 0) {
                    ready.add(nxt);
                }
            }
        }
        for (Long id : gapIds) {
            if (visited.add(id)) {
                orderedGap.add(id);
            }
        }

        // 4) 预算分箱
        List<SkillGapStep> sprintSteps = new ArrayList<>();
        List<SkillGapStep> overflowSteps = new ArrayList<>();
        int usedMinutes = 0;
        int order = 1;
        for (Long id : orderedGap) {
            NodeState n = byId.get(id);
            int estMinutes = estimateMinutes(n);
            boolean isGoalNode = targetIds.contains(id);
            String role = isGoalNode ? "GOAL_SKILL" : "PREREQ_GAP";
            String roleLabel = isGoalNode ? "目标技能" : "前置缺口";
            String planType = pickPlanType(n);
            String actionLabel = pickActionLabel(n);
            String route = buildRoute(n, planType);
            String reason = isGoalNode
                    ? "直接服务于目标主题（当前掌握 " + Math.round(n.thetaPercent()) + "%）"
                    : "目标技能的未达标先修依赖（当前掌握 " + Math.round(n.thetaPercent()) + "%）";

            boolean fits = sprintSteps.isEmpty() || (usedMinutes + estMinutes <= budget);
            SkillGapStep step = new SkillGapStep(
                    order++, n.knowledgePointId(), n.courseId(), n.name(),
                    role, roleLabel, n.thetaPercent(), estMinutes,
                    planType, actionLabel, route, reason, fits
            );
            if (fits) {
                sprintSteps.add(step);
                usedMinutes += estMinutes;
            } else {
                overflowSteps.add(step);
            }
        }

        List<String> targetNames = targetIds.stream().map(id -> byId.get(id).name()).toList();
        String note = switch (mappingMode) {
            case "FALLBACK_WEAK_HUBS" -> "目标文本未直接匹配到特定知识点名称，已自动回退聚焦当前课程最薄弱的 2 个核心概念。";
            case "EXPLICIT_POINTS" -> "已按你勾选的目标知识点回溯先修依赖，跳过 " + masteredSkipCount + " 个已稳固掌握节点。";
            default -> "已根据学习目标映射至 " + targetNames.size() + " 个核心技能并完成技能缺口裁剪（跳过 " + masteredSkipCount + " 个已掌握先修）。";
        };

        return new GoalSkillGapResponse(
                goalText,
                budget,
                mappingMode,
                targetNames,
                closureIds.size(),
                masteredSkipCount,
                gapIds.size(),
                usedMinutes,
                savedMinutes,
                readiness,
                List.copyOf(sprintSteps),
                List.copyOf(overflowSteps),
                note
        );
    }

    private record ScoredNode(NodeState node, int score) {
    }

    private static List<ScoredNode> matchByGoalText(List<NodeState> states, String goalText) {
        String lowerGoal = goalText.toLowerCase(Locale.ROOT);
        Set<String> goalBigrams = bigrams(lowerGoal);
        List<ScoredNode> scored = new ArrayList<>();
        for (NodeState n : states) {
            String lowerName = (n.name() == null ? "" : n.name()).toLowerCase(Locale.ROOT);
            String lowerEntity = (n.graphEntity() == null ? "" : n.graphEntity()).toLowerCase(Locale.ROOT);
            int score = 0;
            if (!lowerName.isEmpty() && lowerGoal.contains(lowerName)) {
                score += 10;
            }
            if (!lowerEntity.isEmpty() && lowerGoal.contains(lowerEntity)) {
                score += 8;
            }
            for (String bg : bigrams(lowerName)) {
                if (goalBigrams.contains(bg)) {
                    score += 2;
                }
            }
            if (score > 0) {
                scored.add(new ScoredNode(n, score));
            }
        }
        scored.sort(Comparator.comparingInt(ScoredNode::score).reversed()
                .thenComparingDouble(s -> s.node().theta()));
        return scored;
    }

    private static Set<String> bigrams(String s) {
        String compact = s.replaceAll("[\\s，。！？、；：（）()]+", "");
        Set<String> set = new LinkedHashSet<>();
        for (int i = 0; i < compact.length() - 1; i++) {
            set.add(compact.substring(i, i + 2));
        }
        return set;
    }

    private static int estimateMinutes(NodeState n) {
        if ("DUE".equals(n.reviewUrgency())) {
            return 10;
        }
        if (n.theta() < 0.35 || !n.sectionCompleted()) {
            return 20;
        }
        return 15;
    }

    private static String pickPlanType(NodeState n) {
        if ("DUE".equals(n.reviewUrgency()) || n.unmasteredWrongCount() > 0) {
            return "REVIEW";
        }
        if (!n.sectionCompleted() || n.theta() < 0.35) {
            return "READING";
        }
        return "PRACTICE";
    }

    private static String pickActionLabel(NodeState n) {
        if ("DUE".equals(n.reviewUrgency())) {
            return "闪卡主动回忆复习";
        }
        if (!n.sectionCompleted() || n.theta() < 0.35) {
            return n.microLessonId() != null ? "精读证据微课" : "课程章节精读";
        }
        return "靶向专项练习";
    }

    private static String buildRoute(NodeState n, String planType) {
        if ("REVIEW".equals(planType)) {
            return "/review";
        }
        if ("READING".equals(planType)) {
            return n.microLessonId() != null
                    ? "/micro-lessons/" + n.microLessonId()
                    : "/courses?courseId=" + n.courseId();
        }
        String enc = URLEncoder.encode(n.name() == null ? "" : n.name(), StandardCharsets.UTF_8);
        return "/practice?courseId=" + n.courseId() + "&knowledgePointId=" + n.knowledgePointId() + "&topic=" + enc;
    }
}
