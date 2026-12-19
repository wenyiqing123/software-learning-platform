package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 面向日常助教问答与分步引导的图谱检索增强器。
 * 在保持外部 Python Bridge 与实验评估基线原样只读的前提下，负责：
 * 1) 高频课程术语别名补全，减少简称失配导致的局部前缀误切；
 * 2) 基于一跳结构化桥接尾实体进行有界二跳扩搜；
 * 3) 对真实检索三元组按主体焦点与相关性分数重排（不改写原始分值）。
 */
@Component
public class KnowledgeRetrievalEnhancer {
    private static final int MAX_REQUEST_ENTITIES = 10;
    private static final int MAX_BRIDGE_ENTITIES = 3;
    private static final int DEFAULT_RELATION_CLUSTER_QUOTA = 2;
    private static final Pattern PUNCTUATION = Pattern.compile("[\\s，。！？、；：,.!?;:（）()【】\\[\\]{}\"“”'‘’<>《》]");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4e00-\\u9fa5]{2,}");
    private static final Pattern COMPARISON_QUERY_PATTERN = Pattern.compile("区别|对比|异同|不同|优缺点|相比");
    private static final Pattern PROCEDURE_QUERY_PATTERN = Pattern.compile("流程|步骤|如何|过程|阶段|怎么");
    private static final Pattern CONSTRAINT_QUERY_PATTERN = Pattern.compile("条件|限制|注意|前提|禁忌|为什么不能");
    private static final Pattern CATALOG_QUERY_PATTERN = Pattern.compile("章节|目录|哪一章|哪一节|大纲");
    private static final Pattern WEAK_CATALOG_PREDICATE = Pattern.compile("所属章节|所属小节|所属篇|章节归属|目录位置|包含小节");

    /** 图谱内自带缩写/全称后缀导致词典子串未直接命中的术语映射 */
    private static final Map<String, AliasRule> COURSE_ALIAS_RULES = Map.ofEntries(
            Map.entry("数据流图", new AliasRule("数据流图DFD", "dfd")),
            Map.entry("数据字典", new AliasRule("数据字典DD", "dd")),
            Map.entry("状态转换图", new AliasRule("状态转换图STD", "std")),
            Map.entry("实体关系图", new AliasRule("实体关系图E-R图", "e-r")),
            Map.entry("e-r图", new AliasRule("实体关系图E-R图", "实体关系图")),
            Map.entry("er图", new AliasRule("实体关系图E-R图", "实体关系图")),
            Map.entry("需求规格说明书", new AliasRule("软件需求规格说明书", "软件需求规格说明书")),
            Map.entry("预订", new AliasRule("订票", "订票")),
            Map.entry("预定", new AliasRule("订票", "订票")),
            Map.entry("mysql", new AliasRule("MySQL", "MySQL")),
            Map.entry("springboot", new AliasRule("SpringBoot", "SpringBoot")),
            Map.entry("spring boot", new AliasRule("SpringBoot", "SpringBoot")),
            Map.entry("vue", new AliasRule("Vue", "Vue")),
            Map.entry("js", new AliasRule("JavaScript", "JavaScript")),
            Map.entry("javascript", new AliasRule("JavaScript", "JavaScript")),
            Map.entry("dom", new AliasRule("DOM", "DOM")),
            Map.entry("bom", new AliasRule("BOM", "BOM")),
            Map.entry("rag", new AliasRule("RAG", "RAG")),
            Map.entry("langchain", new AliasRule("LangChain", "LangChain")),
            Map.entry("tcp/ip", new AliasRule("TCP/IP 体系结构", "TCP/IP 体系结构")),
            Map.entry("大o表示法", new AliasRule("复杂度的大O表示法", "复杂度的大O表示法")),
            Map.entry("黑盒", new AliasRule("黑盒测试", "黑盒测试")),
            Map.entry("白盒", new AliasRule("白盒测试", "白盒测试")),
            Map.entry("ddl", new AliasRule("DDL（表操作）", "DDL（表操作）"))
    );

    private static final List<String> BRIDGE_PREDICATE_KEYWORDS = List.of(
            "包含", "包括", "组成", "元素", "注意", "步骤", "分类", "划分",
            "类型", "规则", "阶段", "环节", "结构", "细化"
    );

    private static final Set<String> STOP_BIGRAMS = Set.of(
            "如何", "怎么", "怎样", "什么", "哪些", "是否", "应该", "应当",
            "需要", "可以", "一般", "通常", "请问", "说明", "介绍", "解释",
            "含义", "区别", "作用", "中的", "之间", "相关", "主要", "具体"
    );

    /** 宽泛目录与学科通用枢纽实体：无新增关键词重合时降权，避免挤占专有概念的二跳扩搜名额 */
    private static final Set<String> GENERIC_OUTLINE_ENTITIES = java.util.stream.Stream.of(
            // Space 2 既有目录容器
            "软件工程课程", "第一篇", "第二篇", "第三篇", "第四篇",
            // Space 3 九大学科 EF-IDF 实测 44 个通用枢纽实体（mean + 2*std）
            "软件测试", "自动化测试", "软件需求说明书",
            "DDL（表操作）", "MySQL",
            "Tomcat", "HTTP协议", "HTTP响应格式",
            "JavaScript", "Vue",
            "R语言", "Anaconda",
            "find命令", "Command模式", "Linux操作系统", "Shell", "Vi", "grep命令",
            "cp命令", "ls命令", "sed", "touch命令", "iconv命令", "tar命令",
            "命令行执行过程", "根目录", "正则表达式",
            "分组交换", "计算机网络", "TCP/IP 体系结构",
            "chain", "LangChain", "model", "RunnableWithMessageHistory", "FewShotPromptTemplate",
            "RAG", "LangChain组件", "StrOutputParser", "conversation_chain", "ChatTongyi",
            "JSONLoader", "messages列表", "AIMessage",
            "O(1)"
    ).map(KnowledgeRetrievalEnhancer::normalize).filter(s -> !s.isEmpty()).collect(java.util.stream.Collectors.toUnmodifiableSet());

    private final PythonKnowledgeClient knowledgeClient;

    public KnowledgeRetrievalEnhancer(PythonKnowledgeClient knowledgeClient) {
        this.knowledgeClient = knowledgeClient;
    }

    /**
     * 执行增强检索：别名对齐 -> 1 跳检索 -> 有界 2 跳扩搜合并 -> 主体相关性排序。
     *
     * @param preferFourArgs 为 true 时统一走四参客户端重载，确保既有 mock 契约兼容。
     */
    public PythonKnowledgeResponse retrieve(
            String question,
            List<String> explicitEntities,
            List<String> historyMessages,
            List<String> historyEntities,
            boolean preferFourArgs
    ) {
        ResolutionPlan plan = buildResolutionPlan(question, explicitEntities);
        PythonKnowledgeResponse first = invokeBridge(
                question, plan.initialEntities(), historyMessages, historyEntities, preferFourArgs);
        if (first == null) {
            return null;
        }

        List<String> bridgeTargets = discoverBridgeEntities(question, first, plan);
        PythonKnowledgeResponse active = first;
        if (!bridgeTargets.isEmpty()) {
            List<String> combined = mergeEntitiesForRequery(plan.initialEntities(), first.entities(), bridgeTargets);
            try {
                PythonKnowledgeResponse expanded = invokeBridge(
                        question, combined, historyMessages, historyEntities, preferFourArgs);
                if (expanded != null && expanded.hasEvidence() && !expanded.triples().isEmpty()) {
                    active = expanded;
                }
            } catch (RuntimeException ignored) {
                // 二跳扩搜偶发异常时安全降级回一跳真实结果，避免整体问答不可用
            }
        }

        if (!active.hasEvidence() || active.triples().isEmpty()) {
            return active;
        }
        PrioritizedResult prioritized = prioritizeTriplesWithNoise(
                question, active.triples(), plan, historyEntities, bridgeTargets);
        List<PythonTriple> ordered = TripleContentOrderingPlanner.orderTriples(
                question,
                prioritized.triples(),
                plan.explicitNormalized(),
                bridgeTargets,
                prioritized.subsumedNoiseSubjects()
        );
        return new PythonKnowledgeResponse(
                active.question(), active.entities(), ordered,
                active.prompt(), active.hasEvidence(), active.promptTemplate());
    }

    private PythonKnowledgeResponse invokeBridge(
            String question,
            List<String> entities,
            List<String> historyMessages,
            List<String> historyEntities,
            boolean preferFourArgs
    ) {
        List<String> safeEntities = entities == null ? List.of() : entities;
        List<String> safeHistoryMessages = historyMessages == null ? List.of() : historyMessages;
        List<String> safeHistoryEntities = historyEntities == null ? List.of() : historyEntities;
        if (!preferFourArgs && safeHistoryMessages.isEmpty() && safeHistoryEntities.isEmpty()) {
            return knowledgeClient.retrieve(question, safeEntities, safeHistoryMessages);
        }
        return knowledgeClient.retrieve(question, safeEntities, safeHistoryMessages, safeHistoryEntities);
    }

    ResolutionPlan buildResolutionPlan(String question, List<String> explicitEntities) {
        String normalizedQuestion = normalize(question);
        List<String> initial = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Set<String> explicitNormalized = new LinkedHashSet<>();

        if (explicitEntities != null) {
            for (String entity : explicitEntities) {
                if (entity == null || entity.isBlank()) continue;
                String trimmed = entity.trim();
                String key = normalize(trimmed);
                if (!key.isEmpty() && seen.add(key)) {
                    initial.add(trimmed);
                    explicitNormalized.add(key);
                }
            }
        }

        List<String> matchedCompoundSources = new ArrayList<>();
        for (Map.Entry<String, AliasRule> entry : COURSE_ALIAS_RULES.entrySet()) {
            String sourceKey = entry.getKey();
            AliasRule rule = entry.getValue();
            if (normalizedQuestion.contains(sourceKey)) {
                matchedCompoundSources.add(sourceKey);
                if (!normalizedQuestion.contains(rule.skipIfContains())) {
                    String canonicalKey = normalize(rule.canonical());
                    if (seen.add(canonicalKey) && initial.size() < MAX_REQUEST_ENTITIES) {
                        initial.add(rule.canonical());
                    }
                }
            }
        }
        return new ResolutionPlan(List.copyOf(initial), Set.copyOf(explicitNormalized), List.copyOf(matchedCompoundSources));
    }

    List<String> discoverBridgeEntities(String question, PythonKnowledgeResponse first, ResolutionPlan plan) {
        if (first.triples() == null || first.triples().isEmpty()) {
            return List.of();
        }
        Set<String> alreadyQueried = new LinkedHashSet<>(plan.explicitNormalized());
        for (String entity : plan.initialEntities()) {
            alreadyQueried.add(normalize(entity));
        }
        for (PythonEntity entity : first.entities()) {
            if (entity != null && entity.canonicalName() != null) {
                alreadyQueried.add(normalize(entity.canonicalName()));
            }
        }

        Set<String> questionTokens = extractMeaningfulBigrams(question);
        Map<String, Integer> localEntityFreq = computeLocalEntityFrequencies(first.triples());
        int totalTriples = first.triples().size();
        List<BridgeCandidate> candidates = new ArrayList<>();
        Set<String> seenObjects = new HashSet<>();

        for (PythonTriple triple : first.triples()) {
            if (triple == null || triple.object() == null || triple.predicate() == null || triple.subject() == null) {
                continue;
            }
            String objectText = triple.object().trim();
            String normalizedObject = normalize(objectText);
            if (normalizedObject.length() < 2 || objectText.length() > 18 || containsSentencePunctuation(objectText)) {
                continue;
            }
            if (alreadyQueried.contains(normalizedObject) || normalizedObject.equals(normalize(triple.subject()))) {
                continue;
            }
            if (!isExpansionPredicate(triple.predicate()) || !seenObjects.add(normalizedObject)) {
                continue;
            }

            // 计算尾实体带来多少“原主语尚未覆盖的新增问题关键词”
            Set<String> subjectTokens = extractMeaningfulBigrams(triple.subject());
            long newOverlap = extractMeaningfulBigrams(objectText).stream()
                    .filter(token -> questionTokens.contains(token) && !subjectTokens.contains(token))
                    .count();
            if (newOverlap > 0 || triple.score() >= 0.75) {
                int freq = localEntityFreq.getOrDefault(normalizedObject, 1);
                double idf = Math.log((totalTriples + 1.0) / (freq + 1.0));
                double genericPenalty = (newOverlap == 0 && GENERIC_OUTLINE_ENTITIES.contains(normalizedObject)) ? 0.15 : 0.0;
                double effectiveScore = triple.score() * (1.0 + 0.15 * idf) - genericPenalty;
                candidates.add(new BridgeCandidate(objectText, newOverlap, effectiveScore));
            }
        }

        return candidates.stream()
                .sorted(Comparator.<BridgeCandidate>comparingLong(BridgeCandidate::newOverlap).reversed()
                        .thenComparing(Comparator.comparingDouble(BridgeCandidate::effectiveScore).reversed()))
                .limit(MAX_BRIDGE_ENTITIES)
                .map(BridgeCandidate::entityName)
                .toList();
    }

    /** 统计一跳检索结果内各归一化实体的局部出现频次，用于 BEKO 风格的逆频度（IDF）特异性加权。 */
    private static Map<String, Integer> computeLocalEntityFrequencies(List<PythonTriple> triples) {
        Map<String, Integer> freq = new HashMap<>();
        if (triples == null) {
            return freq;
        }
        for (PythonTriple triple : triples) {
            if (triple == null) {
                continue;
            }
            String s = normalize(triple.subject());
            String o = normalize(triple.object());
            if (!s.isEmpty()) {
                freq.merge(s, 1, Integer::sum);
            }
            if (!o.isEmpty() && !o.equals(s)) {
                freq.merge(o, 1, Integer::sum);
            }
        }
        return freq;
    }

    private List<String> mergeEntitiesForRequery(
            List<String> initialEntities,
            List<PythonEntity> resolvedEntities,
            List<String> bridgeTargets
    ) {
        List<String> merged = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        addUnique(merged, seen, initialEntities);
        addUnique(merged, seen, bridgeTargets);
        if (resolvedEntities != null) {
            for (PythonEntity hit : resolvedEntities) {
                if (hit != null && hit.canonicalName() != null) {
                    addSingle(merged, seen, hit.canonicalName());
                }
            }
        }
        return merged.size() > MAX_REQUEST_ENTITIES ? List.copyOf(merged.subList(0, MAX_REQUEST_ENTITIES)) : List.copyOf(merged);
    }

    private PrioritizedResult prioritizeTriplesWithNoise(
            String question,
            List<PythonTriple> triples,
            ResolutionPlan plan,
            List<String> historyEntities,
            List<String> bridgeTargets
    ) {
        String normalizedQuestion = normalize(question);
        Set<String> questionTokens = extractMeaningfulBigrams(question);
        Set<String> focusNormalized = new LinkedHashSet<>(plan.explicitNormalized());
        if (historyEntities != null) {
            historyEntities.stream().map(KnowledgeRetrievalEnhancer::normalize).filter(s -> !s.isEmpty()).forEach(focusNormalized::add);
        }
        Set<String> bridgeNormalized = new LinkedHashSet<>();
        for (String target : bridgeTargets) {
            bridgeNormalized.add(normalize(target));
        }

        List<String> compoundAnchors = new ArrayList<>(plan.matchedCompoundSources());
        for (String initial : plan.initialEntities()) {
            String key = normalize(initial);
            if (normalizedQuestion.contains(key)) {
                compoundAnchors.add(key);
            }
        }

        String safeQuestion = question == null ? "" : question;
        boolean comparisonQuery = COMPARISON_QUERY_PATTERN.matcher(safeQuestion).find();
        boolean procedureQuery = PROCEDURE_QUERY_PATTERN.matcher(safeQuestion).find();
        boolean constraintQuery = CONSTRAINT_QUERY_PATTERN.matcher(safeQuestion).find();
        boolean catalogQuery = CATALOG_QUERY_PATTERN.matcher(safeQuestion).find();

        List<ScoredTriple> weighted = new ArrayList<>(triples.size());
        Set<String> subsumedSubjects = new HashSet<>();
        for (PythonTriple triple : triples) {
            String subjectKey = normalize(triple.subject());
            String objectKey = normalize(triple.object());
            String predicate = triple.predicate() == null ? "" : triple.predicate();

            boolean subsumedPrefix = isSubsumedPrefixNoise(
                    subjectKey, normalizedQuestion, compoundAnchors, plan.explicitNormalized(), historyEntities);
            double weight = triple.score();
            if (subsumedPrefix) {
                // 仅被长复合词包裹的局部分词（如“数据流图”误切出“数据流”）降低排序权重，避免遮蔽核心主题证据
                weight -= 0.20;
                if (!subjectKey.isEmpty()) {
                    subsumedSubjects.add(subjectKey);
                }
            } else {
                if (bridgeNormalized.contains(subjectKey) || focusNormalized.contains(subjectKey)) {
                    weight += 0.15;
                }
                if (bridgeNormalized.contains(objectKey) || containsAnyToken(objectKey, questionTokens)) {
                    weight += 0.05;
                }
                if (!isStructuralQuestion(normalizedQuestion) && isExplanatoryPredicate(predicate)) {
                    weight += 0.12;
                }
                if (comparisonQuery && isComparisonPredicate(predicate)) {
                    weight += 0.08;
                }
                if (procedureQuery && isProcedurePredicate(predicate)) {
                    weight += 0.10;
                }
                if (constraintQuery && isConstraintPredicate(predicate)) {
                    weight += 0.12;
                }
            }
            if (!catalogQuery && WEAK_CATALOG_PREDICATE.matcher(predicate).find()) {
                weight -= 0.18;
            }
            weighted.add(new ScoredTriple(triple, weight));
        }
        List<ScoredTriple> sorted = weighted.stream()
                .sorted(Comparator.comparingDouble(ScoredTriple::effectiveScore).reversed())
                .toList();
        List<ScoredTriple> diversified = applyRelationClusterQuota(sorted, DEFAULT_RELATION_CLUSTER_QUOTA);
        List<PythonTriple> ordered = diversified.stream().map(ScoredTriple::triple).toList();
        return new PrioritizedResult(ordered, Set.copyOf(subsumedSubjects));
    }

    /**
     * 借鉴 Huang et al. (KBS 2025) 关系簇配额轮转：
     * 第一趟按 (subject, predicate) 簇限流至 quotaPerCluster 条保障多维属性覆盖，
     * 第二趟按原降序回填剩余三元组，避免总证据条数丢失。
     */
    static List<ScoredTriple> applyRelationClusterQuota(List<ScoredTriple> sorted, int quotaPerCluster) {
        if (sorted == null || sorted.size() <= 1 || quotaPerCluster <= 0) {
            return sorted == null ? List.of() : sorted;
        }
        List<ScoredTriple> primary = new ArrayList<>(sorted.size());
        List<ScoredTriple> overflow = new ArrayList<>();
        Map<String, Integer> clusterCounts = new HashMap<>();
        for (ScoredTriple item : sorted) {
            String clusterKey = normalize(item.triple().subject())
                    + "\u0001" + normalize(item.triple().predicate());
            int count = clusterCounts.getOrDefault(clusterKey, 0);
            if (count < quotaPerCluster) {
                primary.add(item);
                clusterCounts.put(clusterKey, count + 1);
            } else {
                overflow.add(item);
            }
        }
        primary.addAll(overflow);
        return primary;
    }

    private boolean isSubsumedPrefixNoise(
            String candidateNormalized,
            String normalizedQuestion,
            List<String> compoundAnchors,
            Set<String> explicitNormalized,
            List<String> historyEntities
    ) {
        if (candidateNormalized.length() < 2 || explicitNormalized.contains(candidateNormalized)) {
            return false;
        }
        if (historyEntities != null && historyEntities.stream().anyMatch(h -> normalize(h).equals(candidateNormalized))) {
            return false;
        }
        List<int[]> anchorSpans = new ArrayList<>();
        for (String anchor : compoundAnchors) {
            if (anchor.length() <= candidateNormalized.length() || !anchor.contains(candidateNormalized)) continue;
            int idx = 0;
            while ((idx = normalizedQuestion.indexOf(anchor, idx)) >= 0) {
                anchorSpans.add(new int[]{idx, idx + anchor.length()});
                idx += anchor.length();
            }
        }
        if (anchorSpans.isEmpty()) {
            return false;
        }
        int foundAt = normalizedQuestion.indexOf(candidateNormalized);
        if (foundAt < 0) {
            return false;
        }
        int cursor = 0;
        while ((cursor = normalizedQuestion.indexOf(candidateNormalized, cursor)) >= 0) {
            int start = cursor;
            int end = cursor + candidateNormalized.length();
            boolean insideAnchor = anchorSpans.stream().anyMatch(span -> start >= span[0] && end <= span[1]);
            if (!insideAnchor) {
                return false;
            }
            cursor += candidateNormalized.length();
        }
        return true;
    }

    private static boolean containsAnyToken(String normalizedText, Set<String> tokens) {
        for (String token : tokens) {
            if (normalizedText.contains(token)) return true;
        }
        return false;
    }

    private static boolean isExpansionPredicate(String predicate) {
        for (String keyword : BRIDGE_PREDICATE_KEYWORDS) {
            if (predicate.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isStructuralQuestion(String normalizedQuestion) {
        return normalizedQuestion.contains("包含") || normalizedQuestion.contains("组成")
                || normalizedQuestion.contains("构成") || normalizedQuestion.contains("分解");
    }

    private static boolean isExplanatoryPredicate(String predicate) {
        return predicate != null && (predicate.contains("说明") || predicate.contains("描述")
                || predicate.contains("定义") || predicate.contains("含义")
                || predicate.contains("处理逻辑") || predicate.contains("规则")
                || predicate.contains("条件"));
    }

    private static boolean isComparisonPredicate(String predicate) {
        return predicate != null && (predicate.contains("区别") || predicate.contains("对比")
                || predicate.contains("特点") || predicate.contains("优势")
                || predicate.contains("缺点") || predicate.contains("适用")
                || predicate.contains("特征"));
    }

    private static boolean isProcedurePredicate(String predicate) {
        return predicate != null && (predicate.contains("步骤") || predicate.contains("流程")
                || predicate.contains("阶段") || predicate.contains("输入")
                || predicate.contains("输出") || predicate.contains("实现")
                || predicate.contains("规则") || predicate.contains("处理逻辑")
                || predicate.contains("语法"));
    }

    private static boolean isConstraintPredicate(String predicate) {
        return predicate != null && (predicate.contains("条件") || predicate.contains("约束")
                || predicate.contains("注意") || predicate.contains("限制")
                || predicate.contains("边界") || predicate.contains("禁止")
                || predicate.contains("前提") || predicate.contains("风险")
                || predicate.contains("适用"));
    }

    private static boolean containsSentencePunctuation(String text) {
        return text.indexOf('，') >= 0 || text.indexOf('。') >= 0 || text.indexOf('；') >= 0
                || text.indexOf('：') >= 0 || text.indexOf('、') >= 0 || text.indexOf(',') >= 0;
    }

    private static Set<String> extractMeaningfulBigrams(String text) {
        if (text == null || text.isBlank()) return Set.of();
        Set<String> tokens = new LinkedHashSet<>();
        Matcher matcher = CJK_RUN.matcher(text);
        while (matcher.find()) {
            String segment = matcher.group();
            for (int i = 0; i <= segment.length() - 2; i++) {
                String bigram = segment.substring(i, i + 2);
                if (!STOP_BIGRAMS.contains(bigram)) {
                    tokens.add(bigram);
                }
            }
        }
        return tokens;
    }

    private static void addUnique(List<String> target, Set<String> seen, List<String> items) {
        if (items == null) return;
        for (String item : items) {
            addSingle(target, seen, item);
        }
    }

    private static void addSingle(List<String> target, Set<String> seen, String raw) {
        if (raw == null || raw.isBlank() || target.size() >= MAX_REQUEST_ENTITIES) return;
        String trimmed = raw.trim();
        String key = normalize(trimmed);
        if (!key.isEmpty() && seen.add(key)) {
            target.add(trimmed);
        }
    }

    static String normalize(String value) {
        if (value == null) return "";
        return PUNCTUATION.matcher(value.trim().toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private record AliasRule(String canonical, String skipIfContains) {}
    private record BridgeCandidate(String entityName, long newOverlap, double effectiveScore) {}
    record ScoredTriple(PythonTriple triple, double effectiveScore) {}
    private record PrioritizedResult(List<PythonTriple> triples, Set<String> subsumedNoiseSubjects) {}
    record ResolutionPlan(List<String> initialEntities, Set<String> explicitNormalized, List<String> matchedCompoundSources) {}
}
