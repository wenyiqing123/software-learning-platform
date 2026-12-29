package edu.wfust.learning.ai;

import edu.wfust.learning.ai.CodeReviewClinicModels.ClinicEvaluateRequest;
import edu.wfust.learning.ai.CodeReviewClinicModels.ClinicEvaluateResponse;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.CodeReviewClinicEvaluator;
import edu.wfust.learning.common.pedagogy.CodeReviewClinicEvaluator.ClinicCasePublicView;
import edu.wfust.learning.common.pedagogy.CodeReviewClinicEvaluator.ClinicEvaluationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

/**
 * 代码坏味道走查诊所服务（全程纯静态确定性评测，不执行任何用户代码，图谱离线可平滑降级）。
 */
@Service
public class CodeReviewClinicService {
    private static final Logger log = LoggerFactory.getLogger(CodeReviewClinicService.class);

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;

    public CodeReviewClinicService(KnowledgeRetrievalEnhancer retrievalEnhancer) {
        this.retrievalEnhancer = retrievalEnhancer;
    }

    public List<ClinicCasePublicView> listCases() {
        return CodeReviewClinicEvaluator.listPublicCases();
    }

    public ClinicEvaluateResponse evaluate(ClinicEvaluateRequest request) {
        if (request == null || !CodeReviewClinicEvaluator.exists(request.caseId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "代码走查案例不存在");
        }
        ClinicEvaluationResult eval = CodeReviewClinicEvaluator.evaluate(
                request.caseId(),
                request.identifiedLines() == null ? List.of() : request.identifiedLines(),
                request.selectedPrinciple(),
                request.refactorIdea()
        );
        List<String> triples = new ArrayList<>();
        boolean graphAvailable = false;
        List<String> concepts = CodeReviewClinicEvaluator.relatedConceptsFor(request.caseId());
        if (retrievalEnhancer != null && !concepts.isEmpty()) {
            try {
                String primary = concepts.getFirst();
                PythonKnowledgeResponse resp = retrievalEnhancer.retrieve(
                        primary, concepts, List.of(), List.of(), true);
                if (resp != null && !resp.triples().isEmpty()) {
                    graphAvailable = true;
                    for (PythonTriple t : resp.triples()) {
                        if (t == null || t.subject() == null || t.predicate() == null || t.object() == null) continue;
                        triples.add(t.subject().strip() + " — " + t.predicate().strip() + " — " + t.object().strip());
                        if (triples.size() >= 6) break;
                    }
                }
            } catch (Exception ex) {
                log.debug("Code clinic graph grounding degraded (case={}): {}", request.caseId(), ex.getMessage());
            }
        }
        return new ClinicEvaluateResponse(eval, graphAvailable, triples);
    }
}
