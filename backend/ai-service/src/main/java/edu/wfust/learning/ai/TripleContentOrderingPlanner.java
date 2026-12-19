package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonTriple;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 借鉴 KGCDP-T（Rong et al., Knowledge-Based Systems 2024）的免训练确定性三元组内容规划器：
 * <ol>
 *   <li>Triple Coverage 归一化去重：保留原文溯源更完整、分数更高的三元组；</li>
 *   <li>Group Planning 主题分组与组间排序：核心概念 -> 对比概念 -> 二跳细化展开 -> 关联支撑 -> 前缀噪声垫底；</li>
 *   <li>Static Planning 五槽位认知拓扑排序：分类/先修 -> 定义/实质 -> 组成/结构 -> 机制/规则 -> 边界/约束。</li>
 * </ol>
 */
public final class TripleContentOrderingPlanner {
    private static final Pattern COMPARISON_QUERY_PATTERN =
            Pattern.compile("区别|对比|异同|不同|优缺点|相比");

    private static final Pattern SLOT_1_PATTERN =
            Pattern.compile("属于|分类|类型|先修|前置|基础|依赖|归类|划分");
    private static final Pattern SLOT_2_PATTERN =
            Pattern.compile("定义|含义|实质|是指|概念|本质|表示|作用|目的|简介|说明|描述");
    private static final Pattern SLOT_3_PATTERN =
            Pattern.compile("包含|包括|组成|构成|元素|结构|子系统|组件|字段|成员");
    private static final Pattern SLOT_4_PATTERN =
            Pattern.compile("流程|步骤|阶段|实现|处理逻辑|规则|算法|语法|用法|机制|方法|原理|计算|执行");
    private static final Pattern SLOT_5_PATTERN =
            Pattern.compile("条件|约束|注意|限制|边界|禁止|缺点|风险|前提|适用|例外|禁忌|错误");

    private TripleContentOrderingPlanner() {
    }

    /** 组内五槽位认知顺序枚举，ordinal 即组内拓扑排序优先级。 */
    public enum CognitiveSlot {
        SLOT_1_TAXONOMY_PREREQ("分类/先修"),
        SLOT_2_DEFINITION_ESSENCE("定义/实质"),
        SLOT_3_STRUCTURE_COMPONENT("组成/结构"),
        SLOT_4_MECHANISM_RULE("机制/规则"),
        SLOT_5_BOUNDARY_CONSTRAINT("边界/约束");

        private final String label;

        CognitiveSlot(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 主题组角色与组间话语排序优先级。 */
    public enum TopicRole {
        PRIMARY_FOCUS(1, "核心概念"),
        CONTRAST_FOCUS(2, "对比概念"),
        CHILD_ELABORATION(3, "细化展开"),
        CONTEXT_SUPPORT(4, "关联支撑"),
        NOISE_TAIL(5, "补充参考");

        private final int rank;
        private final String label;

        TopicRole(int rank, String label) {
            this.rank = rank;
            this.label = label;
        }

        public int rank() {
            return rank;
        }

        public String label() {
            return label;
        }
    }

    public record TripleTopicGroup(
            int groupIndex,
            String topicKey,
            String displaySubject,
            TopicRole role,
            List<PythonTriple> triples
    ) {
        public TripleTopicGroup {
            triples = triples == null ? List.of() : List.copyOf(triples);
        }
    }

    public static CognitiveSlot classifySlot(PythonTriple triple) {
        if (triple == null) {
            return CognitiveSlot.SLOT_4_MECHANISM_RULE;
        }
        String predicate = triple.predicate() == null ? "" : triple.predicate().trim();
        boolean hasQualifiers = triple.provenance() != null
                && triple.provenance().qualifiers() != null
                && !triple.provenance().qualifiers().isEmpty();

        if (!predicate.isEmpty()) {
            if (SLOT_5_PATTERN.matcher(predicate).find()) {
                return CognitiveSlot.SLOT_5_BOUNDARY_CONSTRAINT;
            }
            if (SLOT_1_PATTERN.matcher(predicate).find()) {
                return CognitiveSlot.SLOT_1_TAXONOMY_PREREQ;
            }
            if (SLOT_2_PATTERN.matcher(predicate).find()) {
                return CognitiveSlot.SLOT_2_DEFINITION_ESSENCE;
            }
            if (SLOT_3_PATTERN.matcher(predicate).find()) {
                return CognitiveSlot.SLOT_3_STRUCTURE_COMPONENT;
            }
            if (SLOT_4_PATTERN.matcher(predicate).find()) {
                return hasQualifiers
                        ? CognitiveSlot.SLOT_5_BOUNDARY_CONSTRAINT
                        : CognitiveSlot.SLOT_4_MECHANISM_RULE;
            }
        }
        return hasQualifiers
                ? CognitiveSlot.SLOT_5_BOUNDARY_CONSTRAINT
                : CognitiveSlot.SLOT_4_MECHANISM_RULE;
    }

    public static List<PythonTriple> orderTriples(String question, List<PythonTriple> triples) {
        return orderTriples(question, triples, Set.of(), List.of(), Set.of());
    }

    public static List<PythonTriple> orderTriples(
            String question,
            List<PythonTriple> triples,
            Set<String> explicitNormalized,
            List<String> bridgeTargets
    ) {
        return orderTriples(question, triples, explicitNormalized, bridgeTargets, Set.of());
    }

    public static List<PythonTriple> orderTriples(
            String question,
            List<PythonTriple> triples,
            Set<String> explicitNormalized,
            List<String> bridgeTargets,
            Set<String> subsumedNoiseSubjects
    ) {
        if (triples == null || triples.isEmpty()) {
            return List.of();
        }
        List<PythonTriple> deduped = deduplicateWithCoverage(triples);
        // 小集合保护：不足 3 条时保留原有标量重排次序，避免打乱简单直接作答顺序
        if (deduped.size() < 3) {
            return deduped;
        }

        List<TripleTopicGroup> groups = buildPlannedGroups(
                question, deduped, explicitNormalized, bridgeTargets, subsumedNoiseSubjects);
        List<PythonTriple> flattened = new ArrayList<>(deduped.size());
        for (TripleTopicGroup group : groups) {
            flattened.addAll(group.triples());
        }
        return List.copyOf(flattened);
    }

    /**
     * 按输入列表当前顺序将相邻同主语三元组归组，绝不修改原有索引顺序（供 Prompt 线性化渲染主题组头）。
     */
    public static List<TripleTopicGroup> groupInCurrentOrder(
            String question,
            List<PythonTriple> orderedTriples,
            Set<String> explicitNormalized,
            List<String> bridgeTargets
    ) {
        if (orderedTriples == null || orderedTriples.isEmpty()) {
            return List.of();
        }
        boolean comparison = isComparisonQuery(question);
        String normQuestion = KnowledgeRetrievalEnhancer.normalize(question);
        Set<String> explicitKeys = normalizeKeySet(explicitNormalized);
        Set<String> bridgeKeys = normalizeKeyList(bridgeTargets);

        List<TripleTopicGroup> groups = new ArrayList<>();
        int cursor = 0;
        boolean primaryAssigned = false;
        while (cursor < orderedTriples.size()) {
            PythonTriple first = orderedTriples.get(cursor);
            String subject = safeSubject(first);
            String key = KnowledgeRetrievalEnhancer.normalize(subject);
            List<PythonTriple> bucket = new ArrayList<>();
            bucket.add(first);
            cursor++;
            while (cursor < orderedTriples.size()) {
                PythonTriple next = orderedTriples.get(cursor);
                if (KnowledgeRetrievalEnhancer.normalize(safeSubject(next)).equals(key)) {
                    bucket.add(next);
                    cursor++;
                } else {
                    break;
                }
            }
            TopicRole role;
            if (!primaryAssigned) {
                role = TopicRole.PRIMARY_FOCUS;
                primaryAssigned = true;
            } else if (comparison && (explicitKeys.contains(key) || (!key.isEmpty() && normQuestion.contains(key)))) {
                role = TopicRole.CONTRAST_FOCUS;
            } else if (bridgeKeys.contains(key)) {
                role = TopicRole.CHILD_ELABORATION;
            } else {
                role = TopicRole.CONTEXT_SUPPORT;
            }
            groups.add(new TripleTopicGroup(groups.size() + 1, key, subject, role, bucket));
        }
        return List.copyOf(groups);
    }

    public static boolean isComparisonQuery(String question) {
        return question != null && COMPARISON_QUERY_PATTERN.matcher(question).find();
    }

    private static List<PythonTriple> deduplicateWithCoverage(List<PythonTriple> triples) {
        Map<String, PythonTriple> unique = new LinkedHashMap<>();
        for (PythonTriple triple : triples) {
            if (triple == null) {
                continue;
            }
            String key = KnowledgeRetrievalEnhancer.normalize(triple.subject())
                    + "\u0001" + KnowledgeRetrievalEnhancer.normalize(triple.predicate())
                    + "\u0001" + KnowledgeRetrievalEnhancer.normalize(triple.object());
            PythonTriple existing = unique.get(key);
            if (existing == null || isBetterCoverage(triple, existing)) {
                unique.put(key, triple);
            }
        }
        return List.copyOf(unique.values());
    }

    private static boolean isBetterCoverage(PythonTriple candidate, PythonTriple existing) {
        int candQuoteLen = quoteLength(candidate);
        int existQuoteLen = quoteLength(existing);
        if (candQuoteLen != existQuoteLen) {
            return candQuoteLen > existQuoteLen;
        }
        return Double.compare(candidate.score(), existing.score()) > 0;
    }

    private static int quoteLength(PythonTriple triple) {
        if (triple == null || triple.provenance() == null || triple.provenance().evidenceQuote() == null) {
            return 0;
        }
        return triple.provenance().evidenceQuote().trim().length();
    }

    private static List<TripleTopicGroup> buildPlannedGroups(
            String question,
            List<PythonTriple> deduped,
            Set<String> explicitNormalized,
            List<String> bridgeTargets,
            Set<String> subsumedNoiseSubjects
    ) {
        String normQuestion = KnowledgeRetrievalEnhancer.normalize(question);
        boolean comparison = isComparisonQuery(question);
        Set<String> explicitKeys = normalizeKeySet(explicitNormalized);
        Set<String> bridgeKeys = normalizeKeyList(bridgeTargets);
        Set<String> noiseKeys = normalizeKeySet(subsumedNoiseSubjects);

        Map<String, GroupBuilder> builders = new LinkedHashMap<>();
        for (int i = 0; i < deduped.size(); i++) {
            final int itemIdx = i;
            PythonTriple triple = deduped.get(i);
            String subject = safeSubject(triple);
            String key = KnowledgeRetrievalEnhancer.normalize(subject);
            GroupBuilder builder = builders.computeIfAbsent(
                    key, k -> new GroupBuilder(k, subject, itemIdx));
            builder.add(triple, itemIdx);
        }

        // 先识别显式或问题正文直接命中的候选焦点组
        List<GroupBuilder> focusCandidates = new ArrayList<>();
        Set<String> assignedNoise = new HashSet<>();
        Set<String> assignedChild = new HashSet<>();
        for (GroupBuilder gb : builders.values()) {
            if (noiseKeys.contains(gb.topicKey)) {
                gb.role = TopicRole.NOISE_TAIL;
                assignedNoise.add(gb.topicKey);
                continue;
            }
            boolean isExplicit = explicitKeys.contains(gb.topicKey);
            boolean inQuestion = !gb.topicKey.isEmpty() && gb.topicKey.length() >= 2 && normQuestion.contains(gb.topicKey);
            if (!isExplicit && bridgeKeys.contains(gb.topicKey)) {
                gb.role = TopicRole.CHILD_ELABORATION;
                assignedChild.add(gb.topicKey);
                continue;
            }
            if (isExplicit || inQuestion) {
                gb.questionPos = inQuestion ? normQuestion.indexOf(gb.topicKey) : Integer.MAX_VALUE;
                gb.isExplicit = isExplicit;
                focusCandidates.add(gb);
            } else {
                gb.role = TopicRole.CONTEXT_SUPPORT;
            }
        }

        focusCandidates.sort(Comparator
                .comparing((GroupBuilder gb) -> !gb.isExplicit)
                .thenComparingInt(gb -> gb.questionPos)
                .thenComparing(Comparator.comparingDouble((GroupBuilder gb) -> gb.maxScore).reversed())
                .thenComparingInt(gb -> gb.firstAppearance));

        boolean hasPrimary = false;
        for (int i = 0; i < focusCandidates.size(); i++) {
            GroupBuilder gb = focusCandidates.get(i);
            if (i == 0) {
                gb.role = TopicRole.PRIMARY_FOCUS;
                hasPrimary = true;
            } else if (comparison) {
                gb.role = TopicRole.CONTRAST_FOCUS;
            } else {
                gb.role = TopicRole.CONTEXT_SUPPORT;
            }
        }

        if (!hasPrimary) {
            builders.values().stream()
                    .filter(gb -> !assignedNoise.contains(gb.topicKey) && !assignedChild.contains(gb.topicKey))
                    .max(Comparator.comparingDouble((GroupBuilder gb) -> gb.maxScore)
                            .thenComparing(Comparator.comparingInt((GroupBuilder gb) -> gb.firstAppearance).reversed()))
                    .or(() -> builders.values().stream()
                            .filter(gb -> !assignedNoise.contains(gb.topicKey))
                            .max(Comparator.comparingDouble((GroupBuilder gb) -> gb.maxScore)))
                    .ifPresent(gb -> gb.role = TopicRole.PRIMARY_FOCUS);
        }

        List<GroupBuilder> orderedBuilders = builders.values().stream()
                .sorted(Comparator.comparingInt((GroupBuilder gb) -> gb.role.rank())
                        .thenComparing(Comparator.comparingDouble((GroupBuilder gb) -> gb.maxScore).reversed())
                        .thenComparingInt(gb -> gb.firstAppearance))
                .toList();

        List<TripleTopicGroup> result = new ArrayList<>(orderedBuilders.size());
        for (int i = 0; i < orderedBuilders.size(); i++) {
            GroupBuilder gb = orderedBuilders.get(i);
            gb.items.sort(Comparator.comparingInt((IndexedItem it) -> classifySlot(it.triple()).ordinal())
                    .thenComparingInt(IndexedItem::originalIndex));
            List<PythonTriple> sortedTriples = gb.items.stream().map(IndexedItem::triple).toList();
            result.add(new TripleTopicGroup(i + 1, gb.topicKey, gb.displaySubject, gb.role, sortedTriples));
        }
        return List.copyOf(result);
    }

    private static Set<String> normalizeKeySet(Set<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        Set<String> out = new HashSet<>();
        for (String item : raw) {
            String key = KnowledgeRetrievalEnhancer.normalize(item);
            if (!key.isEmpty()) {
                out.add(key);
            }
        }
        return out;
    }

    private static Set<String> normalizeKeyList(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        Set<String> out = new HashSet<>();
        for (String item : raw) {
            String key = KnowledgeRetrievalEnhancer.normalize(item);
            if (!key.isEmpty()) {
                out.add(key);
            }
        }
        return out;
    }

    private static String safeSubject(PythonTriple triple) {
        if (triple == null || triple.subject() == null || triple.subject().isBlank()) {
            return "课程概念";
        }
        return triple.subject().trim();
    }

    private record IndexedItem(int originalIndex, PythonTriple triple) {
    }

    private static final class GroupBuilder {
        final String topicKey;
        final String displaySubject;
        final int firstAppearance;
        final List<IndexedItem> items = new ArrayList<>();
        double maxScore = Double.NEGATIVE_INFINITY;
        TopicRole role = TopicRole.CONTEXT_SUPPORT;
        boolean isExplicit;
        int questionPos = Integer.MAX_VALUE;

        GroupBuilder(String topicKey, String displaySubject, int firstAppearance) {
            this.topicKey = topicKey;
            this.displaySubject = displaySubject;
            this.firstAppearance = firstAppearance;
        }

        void add(PythonTriple triple, int originalIndex) {
            items.add(new IndexedItem(originalIndex, triple));
            if (triple.score() > maxScore) {
                maxScore = triple.score();
            }
        }
    }
}
