package edu.wfust.learning.ai;

import edu.wfust.learning.ai.ConceptMapAssessmentModels.ConceptMapChallengeResponse;
import edu.wfust.learning.ai.ConceptMapAssessmentModels.EvaluateConceptMapRequest;
import edu.wfust.learning.ai.ConceptMapAssessmentModels.EvaluateConceptMapResponse;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.StudentEdge;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ConceptMapAssessmentServiceTest {

    @Test
    void hidesReferenceEdgesInChallengeEnforcesOwnerIsolationAndScoresEvaluation() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "需求分析",
                        List.of(),
                        List.of(
                                new PythonTriple("需求分析", "前置于", "概要设计", 0.94),
                                new PythonTriple("概要设计", "前置于", "详细设计", 0.91)
                        ),
                        "",
                        true,
                        ""
                ));

        ConceptMapAssessmentService service = new ConceptMapAssessmentService(enhancer, new ObjectMapper());
        ConceptMapChallengeResponse challenge = service.createChallenge("stu-1", "需求分析", 6);
        assertThat(challenge.available()).isTrue();
        assertThat(challenge.conceptNodes()).containsExactly("需求分析", "概要设计", "详细设计");
        assertThat(challenge.referenceEdgeCount()).isEqualTo(2);

        // 跨学生提交必须被拒绝
        assertThatThrownBy(() -> service.evaluate("stu-2", new EvaluateConceptMapRequest(
                challenge.challengeId(), List.of())))
                .isInstanceOf(ResponseStatusException.class);

        EvaluateConceptMapResponse evaluated = service.evaluate("stu-1", new EvaluateConceptMapRequest(
                challenge.challengeId(),
                List.of(
                        new StudentEdge("需求分析", "先修", "概要设计"),
                        new StudentEdge("概要设计", "先于", "详细设计")
                )
        ));
        assertThat(evaluated.evaluation().matchedCount()).isEqualTo(2);
        assertThat(evaluated.feynmanCompatibleCovered()).isEqualTo(2);
    }
}
