package edu.wfust.learning.ai;

import tools.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

@Component
public class PromptStrategy {
    private final ObjectMapper objectMapper;
    public PromptStrategy(ObjectMapper objectMapper) { this.objectMapper = objectMapper; }

    public String build(QaMode mode, String question, PythonKnowledgeResponse knowledge) {
        if (mode == QaMode.DIRECT) return question;
        if (knowledge == null) throw AiFailure.knowledge(null);
        if (mode == QaMode.RANKED) {
            if (knowledge.prompt() == null || knowledge.prompt().isBlank()) {
                if (knowledge.triples() == null || knowledge.triples().isEmpty()) {
                    return "当前课程知识图谱暂未检索到与该问题直接相关的三元组。请基于计算机与软件工程课程基础常识做简明、审慎的初步解答，不要编造课程图谱出处。\n问题："
                            + question;
                }
                throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "PYTHON_PROMPT_MISSING",
                        "Python 知识服务未返回原始 Prompt，无法运行 RANKED。", true);
            }
            return knowledge.prompt();
        }
        if (mode == QaMode.ABLATION_FLAT_TRIPLES) {
            return "请根据以下课程知识三元组回答问题，并在句末标注对应编号 `[序号]`。若证据不足，请明确说明。\n"
                    + KnowledgePromptLinearizer.formatFlatTriples(knowledge.triples(), 1)
                    + "\n\n问题：" + question;
        }
        if (mode == QaMode.ABLATION_KGCDP_GROUPED) {
            List<PythonTriple> ordered = orderedTriples(mode, question, knowledge.triples());
            return "请根据以下按主题分组与认知顺序编排的课程知识三元组回答问题，并在句末标注对应编号 `[序号]`。若证据不足，请明确说明。\n"
                    + KnowledgePromptLinearizer.formatGroupedDualSource(question, ordered, 1, false)
                    + "\n\n问题：" + question;
        }
        if (mode == QaMode.HYBRID_KG_PASSAGE) {
            List<PythonTriple> ordered = orderedTriples(mode, question, knowledge.triples());
            return "请根据以下按主题分组与认知顺序编排的课程知识三元组及课件原文摘录回答问题，并在句末标注对应编号 `[序号]`。若证据不足，请明确说明。\n"
                    + KnowledgePromptLinearizer.formatGroupedDualSource(question, ordered, 1, true)
                    + "\n\n问题：" + question;
        }
        List<PythonTriple> triples = orderedTriples(mode, knowledge.triples());
        List<?> rows = triples.stream().map(triple -> mode.injectsScores()
                ? List.of(triple.subject(), triple.predicate(), triple.object(), triple.score())
                : List.of(triple.subject(), triple.predicate(), triple.object())).toList();
        // All factorial variants use exactly this template. Only ordering and score visibility vary.
        return "请根据以下课程知识三元组回答问题。若证据不足，请明确说明。\n三元组："
                + objectMapper.writeValueAsString(rows) + "\n问题：" + question;
    }

    public List<PythonTriple> orderedTriples(QaMode mode, List<PythonTriple> triples) {
        return orderedTriples(mode, "", triples);
    }

    public List<PythonTriple> orderedTriples(QaMode mode, String question, List<PythonTriple> triples) {
        // Match prompt_builder.py: its original is_sort=True order is ascending, with stable ties.
        if (mode == QaMode.ABLATION_SORTED_SCORED || mode == QaMode.ABLATION_WITHOUT_SCORE)
            return triples.stream().sorted(Comparator.comparingDouble(PythonTriple::score)).toList();
        if (mode == QaMode.ABLATION_KGCDP_GROUPED || mode == QaMode.HYBRID_KG_PASSAGE)
            return TripleContentOrderingPlanner.orderTriples(question, triples, Set.of(), List.of(), Set.of());
        return triples;
    }
}
