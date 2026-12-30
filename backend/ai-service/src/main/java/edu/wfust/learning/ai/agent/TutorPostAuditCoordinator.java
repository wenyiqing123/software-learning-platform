package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels;
import edu.wfust.learning.common.faithfulness.KnowledgeFaithfulnessAuditor;

import java.util.ArrayList;
import java.util.List;

/**
 * 纯无状态后置忠实度审计协作者（从超长类 TutorAgentOrchestrator 无损抽离）：
 * 负责将检索三元组与限定词转换后调用纯 JDK 21 KnowledgeFaithfulnessAuditor 完成声明级核验。
 */
final class TutorPostAuditCoordinator {

    private TutorPostAuditCoordinator() {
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
