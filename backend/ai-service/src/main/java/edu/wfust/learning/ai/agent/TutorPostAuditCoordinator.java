package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels;
import edu.wfust.learning.common.faithfulness.KnowledgeFaithfulnessAuditor;
import edu.wfust.learning.common.pedagogy.PedagogicalRubricAuditor;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 纯无状态后置忠实度与教学法审计协作者（从超长类 TutorAgentOrchestrator 无损抽离）：
 * 负责将检索三元组与限定词转换后调用纯 JDK 21 KnowledgeFaithfulnessAuditor 与 PedagogicalRubricAuditor 完成在线核验。
 */
final class TutorPostAuditCoordinator {
    private static final Pattern REMEDIATION_HINT_PATTERN =
            Pattern.compile("不对|错了|混淆|误区|理解对吗|对不对|是这样吗|区别|为什么不");

    private TutorPostAuditCoordinator() {
    }

    static PedagogicalRubricAuditor.RubricAuditResult auditPedagogy(
            AnswerRequest request,
            StudentRequestContext reqCtx,
            String verifiedAnswer
    ) {
        if (verifiedAnswer == null || verifiedAnswer.isBlank()) {
            return null;
        }
        try {
            String studentInput = request == null ? "" : request.effectiveQuestion();
            boolean expectsRemediation = studentInput != null
                    && REMEDIATION_HINT_PATTERN.matcher(studentInput).find();
            boolean disallowDirectAnswer = (reqCtx != null && reqCtx.socraticMode())
                    || (request != null && "SOCRATIC".equalsIgnoreCase(request.pedagogicalOverride()));
            return PedagogicalRubricAuditor.audit(
                    studentInput, verifiedAnswer, expectsRemediation, disallowDirectAnswer);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    static FaithfulnessModels.FaithfulnessAuditReport auditFaithfulness(
            AgentScopeProperties properties,
            AnswerRequest request,
            StudentRequestContext reqCtx,
            String verifiedAnswer
    ) {
        if (properties == null || !properties.getFaithfulness().isEnabled()
                || reqCtx == null || !reqCtx.hasEvidence() || reqCtx.allowedTriples().isEmpty()
                || verifiedAnswer == null || verifiedAnswer.isBlank()) {
            return null;
        }
        try {
            List<PythonTriple> triples = reqCtx.allowedTriples();
            List<FaithfulnessModels.EvidenceTripleInput> inputs = new ArrayList<>(triples.size());
            for (int i = 0; i < triples.size(); i++) {
                PythonTriple t = triples.get(i);
                if (t == null) {
                    continue;
                }
                String quote = "";
                List<FaithfulnessModels.QualifierInput> qualifiers = List.of();
                if (t.provenance() != null) {
                    quote = t.provenance().evidenceQuote() == null ? "" : t.provenance().evidenceQuote();
                    if (t.provenance().qualifiers() != null && !t.provenance().qualifiers().isEmpty()) {
                        qualifiers = t.provenance().qualifiers().stream()
                                .filter(q -> q != null && q.text() != null && !q.text().isBlank())
                                .map(q -> new FaithfulnessModels.QualifierInput(q.kind(), q.text()))
                                .toList();
                    }
                }
                inputs.add(new FaithfulnessModels.EvidenceTripleInput(
                        i + 1, t.subject(), t.predicate(), t.object(), quote, qualifiers));
            }
            return KnowledgeFaithfulnessAuditor.audit(
                    request == null ? "" : request.effectiveQuestion(),
                    verifiedAnswer,
                    inputs
            ).orElse(null);
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
