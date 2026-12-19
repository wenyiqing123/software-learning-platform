package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.diagnosis.DiagnosisModels.LearnerProfileType;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.NodeState;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.PathNodePlan;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.PlannedPathway;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.PriorityBreakdown;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.ProfileResult;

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
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * 基于刘超（2026）公式(3)优先级排序与“拓扑排序 + BFS 最简先修裁剪”原则生成可解释学习路径。
 */
public final class KnowledgePathPlanner {
    private static final double ALPHA_OUTDEG = 0.3;
    private static final double BETA_GAP = 0.5;
    private static final double GAMMA_PREREQ = 0.2;
    private static final int MAX_SEED_TARGETS = 3;
    private static final int MAX_PATH_STEPS = 5;

    private KnowledgePathPlanner() { }

    public static PlannedPathway plan(List<NodeState> states, ProfileResult profile) {
        if (states == null || states.isEmpty()) {
            return new PlannedPathway(List.of(), List.of(), false, 0, 0);
        }

        Map<Long, NodeState> byId = new LinkedHashMap<>();
        Map<Long, Integer> outdeg = new HashMap<>();
        for (NodeState s : states) {
            byId.put(s.knowledgePointId(), s);
            outdeg.put(s.knowledgePointId(), 0);
        }
        for (NodeState s : states) {
            for (Long pid : s.prerequisiteIds()) {
                outdeg.computeIfPresent(pid, (k, v) -> v + 1);
            }
        }
        int maxOutdeg = outdeg.values().stream().mapToInt(Integer::intValue).max().orElse(0);

        Map<Long, ComputedPriority> priorityMap = new LinkedHashMap<>();
        for (NodeState s : states) {
            int rawOut = outdeg.getOrDefault(s.knowledgePointId(), 0);
            double normOut = maxOutdeg == 0 ? 0.0 : rawOut / (double) maxOutdeg;
            double gap = Math.max(0.0, 1.0 - s.theta());
            double preReady = computePrereqReadyRatio(s, byId);
            double outC = round4(ALPHA_OUTDEG * normOut);
            double gapC = round4(BETA_GAP * gap);
            double preC = round4(GAMMA_PREREQ * preReady);
            double total = round4(outC + gapC + preC);
            priorityMap.put(s.knowledgePointId(), new ComputedPriority(
                    total, new PriorityBreakdown(rawOut, outC, gapC, preC)));
        }

        Comparator<NodeState> byPriorityDesc = Comparator
                .comparingDouble((NodeState s) -> priorityMap.get(s.knowledgePointId()).score()).reversed()
                .thenComparing(s -> s.sortOrder() == null ? Integer.MAX_VALUE : s.sortOrder())
                .thenComparingLong(NodeState::knowledgePointId);

        List<NodeState> weakCandidates = states.stream()
                .filter(s -> s.weak() || "DUE".equals(s.reviewUrgency()))
                .sorted(byPriorityDesc)
                .toList();

        List<PathNodePlan> rankedWeakNodes = weakCandidates.stream()
                .map(s -> toPlan(0, s, priorityMap.get(s.knowledgePointId()), byId, profile, "WEAK_TARGET", "核心薄弱攻坚"))
                .toList();

        List<NodeState> seeds = weakCandidates.stream().limit(MAX_SEED_TARGETS).toList();
        if (seeds.isEmpty()) {
            seeds = states.stream()
                    .filter(s -> s.theta() < 0.65 || "FADING".equals(s.reviewUrgency()))
                    .sorted(byPriorityDesc)
                    .limit(MAX_SEED_TARGETS)
                    .toList();
        }
        if (seeds.isEmpty()) {
            seeds = states.stream()
                    .sorted(Comparator.comparingDouble(NodeState::theta)
                            .thenComparing(s -> s.sortOrder() == null ? Integer.MAX_VALUE : s.sortOrder()))
                    .limit(2)
                    .toList();
        }

        Set<Long> seedIds = new LinkedHashSet<>();
        seeds.forEach(s -> seedIds.add(s.knowledgePointId()));

        // 从目标节点沿先修边反向 BFS，仅补充未稳固掌握或 DUE 的前置辅助节点，已稳固掌握祖先予以裁剪并统计减负规模
        Set<Long> subgraphIds = new LinkedHashSet<>(seedIds);
        Set<Long> prunedIds = new LinkedHashSet<>();
        ArrayDeque<Long> queue = new ArrayDeque<>(seedIds);
        while (!queue.isEmpty()) {
            Long currentId = queue.poll();
            NodeState current = byId.get(currentId);
            if (current == null) continue;
            for (Long pid : current.prerequisiteIds()) {
                NodeState prereq = byId.get(pid);
                if (prereq == null || subgraphIds.contains(pid)) continue;
                boolean prereqNeedsFix = !prereq.unlockReady() || prereq.weak() || "DUE".equals(prereq.reviewUrgency());
                if (prereqNeedsFix) {
                    subgraphIds.add(pid);
                    queue.add(pid);
                } else {
                    prunedIds.add(pid);
                }
            }
        }
        prunedIds.removeAll(subgraphIds);
        int prunedMasteredCount = prunedIds.size();
        int estimatedSavedMinutes = prunedMasteredCount * 15;

        // 在诱导子图上执行 Kahn 拓扑排序（含环路安全防呆）
        Map<Long, Integer> inDegree = new HashMap<>();
        Map<Long, List<Long>> adj = new HashMap<>();
        for (Long id : subgraphIds) {
            inDegree.put(id, 0);
            adj.put(id, new ArrayList<>());
        }
        for (Long id : subgraphIds) {
            NodeState node = byId.get(id);
            for (Long pid : node.prerequisiteIds()) {
                if (subgraphIds.contains(pid)) {
                    adj.get(pid).add(id);
                    inDegree.compute(id, (k, v) -> (v == null ? 0 : v) + 1);
                }
            }
        }

        PriorityQueue<Long> ready = new PriorityQueue<>((a, b) -> {
            boolean aAux = !seedIds.contains(a);
            boolean bAux = !seedIds.contains(b);
            if (aAux != bAux) return aAux ? -1 : 1;
            int pCmp = Double.compare(priorityMap.get(b).score(), priorityMap.get(a).score());
            if (pCmp != 0) return pCmp;
            int sA = byId.get(a).sortOrder() == null ? Integer.MAX_VALUE : byId.get(a).sortOrder();
            int sB = byId.get(b).sortOrder() == null ? Integer.MAX_VALUE : byId.get(b).sortOrder();
            int sCmp = Integer.compare(sA, sB);
            return sCmp != 0 ? sCmp : Long.compare(a, b);
        });
        for (Map.Entry<Long, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) ready.add(entry.getKey());
        }

        List<Long> topoOrdered = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        while (!ready.isEmpty()) {
            Long id = ready.poll();
            if (!visited.add(id)) continue;
            topoOrdered.add(id);
            for (Long nextId : adj.getOrDefault(id, List.of())) {
                int rem = inDegree.compute(nextId, (k, v) -> (v == null ? 0 : v) - 1);
                if (rem == 0) {
                    ready.add(nextId);
                }
            }
        }

        boolean cycleDetected = topoOrdered.size() < subgraphIds.size();
        if (cycleDetected) {
            subgraphIds.stream()
                    .filter(id -> !visited.contains(id))
                    .sorted(Comparator.comparingInt((Long id) ->
                                    byId.get(id).sortOrder() == null ? Integer.MAX_VALUE : byId.get(id).sortOrder())
                            .thenComparingLong(Long::longValue))
                    .forEach(topoOrdered::add);
        }

        List<Long> finalIds = topoOrdered.stream().limit(MAX_PATH_STEPS).toList();
        List<PathNodePlan> pathwaySteps = new ArrayList<>();
        for (int i = 0; i < finalIds.size(); i++) {
            Long id = finalIds.get(i);
            NodeState s = byId.get(id);
            String roleCode;
            String roleLabel;
            if (!seedIds.contains(id)) {
                roleCode = "PREREQ_FIX";
                roleLabel = "补齐共享先修";
            } else if (!s.weak() || "DUE".equals(s.reviewUrgency()) || "FADING".equals(s.reviewUrgency())) {
                roleCode = "RETENTION_GUARD";
                roleLabel = s.weak() ? "防遗忘重难点攻坚" : "临界防遗忘巩固";
            } else {
                roleCode = "WEAK_TARGET";
                roleLabel = "核心薄弱攻坚";
            }
            pathwaySteps.add(toPlan(i + 1, s, priorityMap.get(id), byId, profile, roleCode, roleLabel));
        }

        return new PlannedPathway(pathwaySteps, rankedWeakNodes, cycleDetected, prunedMasteredCount, estimatedSavedMinutes);
    }

    private static double computePrereqReadyRatio(NodeState node, Map<Long, NodeState> byId) {
        if (node.prerequisiteIds().isEmpty()) {
            return 1.0;
        }
        int valid = 0;
        int ready = 0;
        for (Long pid : node.prerequisiteIds()) {
            NodeState pre = byId.get(pid);
            if (pre == null) continue;
            valid++;
            if (pre.unlockReady()) {
                ready++;
            }
        }
        return valid == 0 ? 1.0 : ready / (double) valid;
    }

    private static PathNodePlan toPlan(
            int stepOrder,
            NodeState state,
            ComputedPriority priority,
            Map<Long, NodeState> byId,
            ProfileResult profile,
            String roleCode,
            String roleLabel
    ) {
        List<String> prereqNames = state.prerequisiteIds().stream()
                .map(byId::get)
                .filter(p -> p != null)
                .map(NodeState::name)
                .toList();

        ResourceMatch match = matchResource(state, profile);
        return new PathNodePlan(
                stepOrder,
                state.knowledgePointId(),
                state.courseId(),
                state.name(),
                state.graphEntity(),
                state.thetaPercent(),
                state.objectiveScorePercent(),
                state.feynmanScorePercent(),
                roleCode,
                roleLabel,
                priority.score(),
                priority.breakdown(),
                prereqNames,
                match.actionType(),
                match.actionLabel(),
                match.resourceName(),
                match.route(),
                match.minutes(),
                state.reviewUrgency()
        );
    }

    static ResourceMatch matchResource(NodeState state, ProfileResult profile) {
        String profileType = profile == null ? "" : profile.profileType();
        String entity = state.graphEntity() != null && !state.graphEntity().isBlank()
                ? state.graphEntity() : state.name();
        String encodedEntity = URLEncoder.encode(entity, StandardCharsets.UTF_8);

        if ("DUE".equals(state.reviewUrgency()) || "FADING".equals(state.reviewUrgency())
                || state.flashcardDue()
                || LearnerProfileType.THRESHOLD_CRITICAL.name().equals(profileType)) {
            if (state.unmasteredWrongCount() > 0) {
                return new ResourceMatch(
                        "SPACED_REVIEW",
                        "间隔复习",
                        "到期错题间隔复习与主动回忆",
                        "/review",
                        12
                );
            }
            return new ResourceMatch(
                    "FLASHCARD_REVIEW",
                    "概念闪卡巩固",
                    "概念闪卡主动回忆练习",
                    "/flashcards?courseId=" + state.courseId(),
                    10
            );
        }

        if (state.theta() < 0.35 || !state.sectionCompleted()) {
            if (state.microLessonId() != null) {
                String microLessonRoute = state.sectionId() != null
                        ? "/micro-lessons?courseId=" + state.courseId() + "&sectionId=" + state.sectionId()
                        : "/micro-lessons?courseId=" + state.courseId();
                return new ResourceMatch(
                        "STUDY_MICRO_LESSON",
                        "学习证据微课",
                        "已发布证据微课：" + safeTitle(state.microLessonTitle(), state.name()),
                        microLessonRoute,
                        20
                );
            }
            if (state.sectionId() != null) {
                return new ResourceMatch(
                        "READ_SECTION",
                        "研读课程小节",
                        "课程精读小节：" + safeTitle(state.sectionTitle(), state.name()),
                        "/courses?courseId=" + state.courseId() + "&sectionId=" + state.sectionId(),
                        20
                );
            }
        }

        if (LearnerProfileType.SINGLE_CONCEPT_FUZZY.name().equals(profileType)
                || (state.attemptCount() > 0 && state.feynmanScorePercent() == null && state.theta() >= 0.45)) {
            return new ResourceMatch(
                    "FEYNMAN_CHECK",
                    "费曼自检复述",
                    "AI 助教费曼自检与图谱证据核对",
                    "/tutor?activity=feynman&entity=" + encodedEntity + "&courseId=" + state.courseId(),
                    15
            );
        }

        if (state.unmasteredWrongCount() > 0) {
            return new ResourceMatch(
                    "WRONG_BOOK_PRACTICE",
                    "错题归因重练",
                    "错题整理四步归因 + 靶向巩固",
                    "/wrong-book",
                    15
            );
        }

        return new ResourceMatch(
                "TARGETED_PRACTICE",
                "专项靶向练习",
                "知识点「" + state.name() + "」专项练习题组",
                "/practice?knowledgePointId=" + state.knowledgePointId(),
                15
        );
    }

    private static String safeTitle(String title, String fallback) {
        return title == null || title.isBlank() ? fallback : title;
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private record ComputedPriority(double score, PriorityBreakdown breakdown) { }

    record ResourceMatch(String actionType, String actionLabel, String resourceName, String route, int minutes) { }
}
