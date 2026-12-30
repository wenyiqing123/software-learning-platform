package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * 纯 JDK 21 知识图谱驱动分层 Parsons 流程/拓扑拼装题引擎（参考 Faded Parsons Problems）：
 * 优先基于 Space 3 图谱多跳链动态构建，图谱离线/稀疏时优雅降级为 4 套经典软件工程生命周期流程模板；
 * 生成结果严格打乱顺序且绝不向学生端泄露标准顺序 ID 数组。
 */
public final class KgParsonsPuzzleEngine {

    public enum Difficulty {
        GUIDED,
        STANDARD,
        CHALLENGE
    }

    public record GraphEdgeInput(String subject, String predicate, String object) { }

    public record ParsonsStepBlock(String stepId, String text, boolean locked) { }

    public record GeneratedParsonsPuzzle(
            String topic,
            String difficulty,
            String source,
            String promptInstruction,
            List<ParsonsStepBlock> shuffledBlocks,
            List<String> expectedStepIds,
            Set<String> distractorStepIds,
            Map<String, String> stepLabelById,
            String academicNote
    ) { }

    public record ParsonsVerifyResult(
            int score,
            boolean passed,
            boolean exactMatch,
            double kendallConsistency,
            double distractorExclusionRate,
            int inversionCount,
            List<String> includedDistractors,
            String firstMisplacedStepLabel,
            String feedback
    ) { }

    private record TemplateChain(String title, List<String> orderedSteps, List<String> distractors) { }

    private static final List<TemplateChain> TEMPLATES = List.of(
            new TemplateChain(
                    "软件开发 V 模型验证流",
                    List.of(
                            "需求分析与确认（SRS）",
                            "概要设计与模块划分",
                            "详细设计与接口规约",
                            "编码实现与单元测试",
                            "集成测试与系统测试",
                            "验收测试与发布交付"
                    ),
                    List.of(
                            "跳过需求确认直接编写全部系统代码",
                            "将线上故障修复替代正式回归测试"
                    )
            ),
            new TemplateChain(
                    "黑盒测试用例设计流程",
                    List.of(
                            "研读需求规格并提取输入输出域",
                            "划分有效等价类与无效等价类",
                            "识别各区间上点、离点与内点",
                            "编写最小无冗余测试用例表",
                            "执行测试并记录缺陷复现步骤"
                    ),
                    List.of(
                            "先修改数据库表结构再补充等价类规则",
                            "仅选取区间正中央单个值完成全量测试"
                    )
            ),
            new TemplateChain(
                    "需求工程迭代流程",
                    List.of(
                            "干系人访谈与原始需求获取",
                            "需求建模与冲突消歧分析",
                            "编制可验证 SRS 规格说明书",
                            "组织需求评审与基线冻结",
                            "实施变更控制与双向追踪"
                    ),
                    List.of(
                            "需求尚未评审直接宣布系统验收完成",
                            "口头变更立即覆盖基线而不记录追踪"
                    )
            ),
            new TemplateChain(
                    "Git 协作与持续集成流",
                    List.of(
                            "基于主干创建特性分支",
                            "编写单元测试与业务实现",
                            "执行本地构建与静态检查",
                            "发起 Pull Request 代码审查",
                            "流水线全绿后合并至主分支"
                    ),
                    List.of(
                            "跳过代码审查直接强推覆盖主干历史",
                            "先合并生产分支再补充缺陷复现测试"
                    )
            )
    );

    private KgParsonsPuzzleEngine() { }

    public static Difficulty parseDifficulty(String raw) {
        if (raw == null || raw.isBlank()) return Difficulty.STANDARD;
        try {
            return Difficulty.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return Difficulty.STANDARD;
        }
    }

    public static GeneratedParsonsPuzzle generate(
            String topic,
            Difficulty difficulty,
            List<GraphEdgeInput> triples,
            long seed
    ) {
        Difficulty diff = difficulty == null ? Difficulty.STANDARD : difficulty;
        String cleanTopic = (topic == null || topic.isBlank()) ? "软件开发 V 模型" : topic.trim();

        List<String> orderedSteps = buildChainFromTriples(triples);
        List<String> distractorPool = new ArrayList<>();
        String source = "KG_CHAIN";

        if (orderedSteps.size() < 4) {
            TemplateChain tpl = selectTemplate(cleanTopic);
            orderedSteps = tpl.orderedSteps();
            distractorPool.addAll(tpl.distractors());
            source = "SE_TEMPLATE_FALLBACK";
        } else {
            // 图谱模式构造合理干扰块（反向误导关系）
            GraphEdgeInput first = triples.getFirst();
            distractorPool.add("逆序假设：先完成「" + first.object() + "」再执行「" + first.subject() + "」");
            if (triples.size() >= 2) {
                GraphEdgeInput last = triples.getLast();
                distractorPool.add("跳过前置：忽略「" + last.subject() + "」直接交付「" + last.object() + "」");
            } else {
                distractorPool.add("跳过验证：省略评审与测试直接宣布上线");
            }
        }

        int distractorCount = switch (diff) {
            case GUIDED -> 0;
            case STANDARD -> 1;
            case CHALLENGE -> Math.min(2, distractorPool.size());
        };

        Map<String, String> labelById = new LinkedHashMap<>();
        List<String> expectedIds = new ArrayList<>();
        List<ParsonsStepBlock> allBlocks = new ArrayList<>();

        for (int i = 0; i < orderedSteps.size(); i++) {
            String id = "s" + (i + 1);
            expectedIds.add(id);
            labelById.put(id, orderedSteps.get(i));
            boolean locked = (diff == Difficulty.GUIDED && i == 0);
            allBlocks.add(new ParsonsStepBlock(id, orderedSteps.get(i), locked));
        }

        Set<String> distractorIds = new LinkedHashSet<>();
        for (int i = 0; i < distractorCount; i++) {
            String id = "d" + (i + 1);
            distractorIds.add(id);
            labelById.put(id, distractorPool.get(i));
            allBlocks.add(new ParsonsStepBlock(id, distractorPool.get(i), false));
        }

        // 若首块锁定（GUIDED），仅打乱其余块；确保结果不与标准序完全相同
        Random rng = new Random(seed);
        if (diff == Difficulty.GUIDED && allBlocks.size() >= 3) {
            List<ParsonsStepBlock> tail = new ArrayList<>(allBlocks.subList(1, allBlocks.size()));
            shuffleNonTrivial(tail, rng);
            List<ParsonsStepBlock> combined = new ArrayList<>();
            combined.add(allBlocks.getFirst());
            combined.addAll(tail);
            allBlocks = combined;
        } else {
            shuffleNonTrivial(allBlocks, rng);
        }

        String instruction = switch (diff) {
            case GUIDED -> "引导档：首步已锚定，请按正确先后顺序排列其余步骤（本档无干扰块）。";
            case STANDARD -> "标准档：请选出正确流程并排序，注意剔除 1 项逻辑干扰步骤。";
            case CHALLENGE -> "挑战档：无锚定提示，请剔除 2 项干扰步骤并还原完整先修/工程顺序。";
        };
        String note = "KG_CHAIN".equals(source)
                ? "基于课程知识图谱 Space 3 多跳关系动态生成，验证指标为 Kendall 一致率与干扰项排除率。"
                : "当前图谱多跳链不足 4 步，已平滑切换为经典软件工程生命周期流程模板（零编造图谱边）。";

        return new GeneratedParsonsPuzzle(
                cleanTopic,
                diff.name(),
                source,
                instruction,
                allBlocks,
                expectedIds,
                distractorIds,
                labelById,
                note
        );
    }

    public static ParsonsVerifyResult verify(
            List<String> expectedStepIds,
            Set<String> distractorStepIds,
            Map<String, String> stepLabelById,
            List<String> submittedStepIds
    ) {
        List<String> safeExpected = expectedStepIds == null ? List.of() : expectedStepIds;
        Set<String> safeDistractors = distractorStepIds == null ? Set.of() : distractorStepIds;
        Map<String, String> labels = stepLabelById == null ? Map.of() : stepLabelById;
        List<String> safeSubmitted = submittedStepIds == null ? List.of() : submittedStepIds;

        // 去重保持学生提交顺序
        List<String> deduped = new ArrayList<>(new LinkedHashSet<>(safeSubmitted));
        Map<String, Integer> expectedIndex = new LinkedHashMap<>();
        for (int i = 0; i < safeExpected.size(); i++) {
            expectedIndex.put(safeExpected.get(i), i);
        }

        List<String> includedDistractors = new ArrayList<>();
        List<String> validSubmitted = new ArrayList<>();
        for (String id : deduped) {
            if (safeDistractors.contains(id)) {
                includedDistractors.add(labels.getOrDefault(id, id));
            } else if (expectedIndex.containsKey(id)) {
                validSubmitted.add(id);
            }
        }

        int totalValid = safeExpected.size();
        int totalPairs = totalValid * (totalValid - 1) / 2;
        int concordant = 0;
        int inversions = 0;
        for (int i = 0; i < validSubmitted.size(); i++) {
            for (int j = i + 1; j < validSubmitted.size(); j++) {
                int idxI = expectedIndex.get(validSubmitted.get(i));
                int idxJ = expectedIndex.get(validSubmitted.get(j));
                if (idxI < idxJ) concordant++;
                else inversions++;
            }
        }

        double kendallConsistency = totalPairs == 0 ? 1.0 : (double) concordant / totalPairs;
        double completeness = totalValid == 0 ? 1.0 : (double) validSubmitted.size() / totalValid;
        double distractorExclusion = safeDistractors.isEmpty()
                ? 1.0
                : Math.max(0.0, 1.0 - (double) includedDistractors.size() / safeDistractors.size());

        boolean exactMatch = includedDistractors.isEmpty() && validSubmitted.equals(safeExpected);

        String firstMisplaced = "";
        for (int i = 0; i < Math.min(validSubmitted.size(), safeExpected.size()); i++) {
            if (!validSubmitted.get(i).equals(safeExpected.get(i))) {
                firstMisplaced = labels.getOrDefault(validSubmitted.get(i), validSubmitted.get(i));
                break;
            }
        }

        int score;
        if (exactMatch) {
            score = 100;
        } else {
            double raw = kendallConsistency * 55.0 + completeness * 25.0 + distractorExclusion * 20.0;
            score = (int) Math.round(Math.max(0.0, Math.min(99.0, raw)));
        }
        boolean passed = score >= 75 && includedDistractors.isEmpty();

        String feedback;
        if (exactMatch) {
            feedback = "完全正确！步骤拓扑顺序与干扰项剔除均 100% 命中标准链路。";
        } else if (!includedDistractors.isEmpty()) {
            feedback = String.format(Locale.ROOT,
                    "仍误选了 %d 项干扰步骤（%s），当前顺序一致率 %.0f%%、逆序对 %d 个。",
                    includedDistractors.size(), String.join("；", includedDistractors), kendallConsistency * 100, inversions);
        } else {
            feedback = String.format(Locale.ROOT,
                    "干扰项已全部排除！但顺序存在 %d 个逆序对（一致率 %.0f%%），建议重点核对「%s」所在位置。",
                    inversions, kendallConsistency * 100, firstMisplaced.isEmpty() ? "缺失步骤" : firstMisplaced);
        }

        return new ParsonsVerifyResult(
                score,
                passed,
                exactMatch,
                round4(kendallConsistency),
                round4(distractorExclusion),
                inversions,
                includedDistractors,
                firstMisplaced,
                feedback
        );
    }

    private static List<String> buildChainFromTriples(List<GraphEdgeInput> triples) {
        if (triples == null || triples.isEmpty()) return List.of();
        List<String> chain = new ArrayList<>();
        Set<String> used = new LinkedHashSet<>();
        for (GraphEdgeInput t : triples) {
            if (t == null || t.subject() == null || t.predicate() == null || t.object() == null) continue;
            String step = t.subject().trim() + " — " + t.predicate().trim() + " → " + t.object().trim();
            if (used.add(step)) {
                chain.add(step);
                if (chain.size() >= 5) break;
            }
        }
        return chain;
    }

    private static TemplateChain selectTemplate(String topic) {
        String lower = topic.toLowerCase(Locale.ROOT);
        if (lower.contains("黑盒") || lower.contains("等价") || lower.contains("边界") || lower.contains("测试")) {
            return TEMPLATES.get(1);
        }
        if (lower.contains("需求") || lower.contains("srs") || lower.contains("用例")) {
            return TEMPLATES.get(2);
        }
        if (lower.contains("git") || lower.contains("分支") || lower.contains("ci") || lower.contains("集成")) {
            return TEMPLATES.get(3);
        }
        return TEMPLATES.getFirst();
    }

    private static <T> void shuffleNonTrivial(List<T> list, Random rng) {
        if (list.size() <= 1) return;
        List<T> original = new ArrayList<>(list);
        for (int attempt = 0; attempt < 5; attempt++) {
            Collections.shuffle(list, rng);
            if (!list.equals(original)) return;
        }
        Collections.swap(list, 0, list.size() - 1);
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
