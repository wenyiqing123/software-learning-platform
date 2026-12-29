package edu.wfust.learning.ai;

import edu.wfust.learning.ai.CaseRubricModels.CasePromptResponse;
import edu.wfust.learning.ai.CaseRubricModels.EvaluateCaseRequest;
import edu.wfust.learning.ai.CaseRubricModels.EvaluateCaseResponse;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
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

class CaseRubricServiceTest {

    @Test
    void generatesPublicDimensionsEnforcesOwnerCheckAndEvaluatesWithRuleFallback() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "黑盒测试",
                        List.of(),
                        List.of(
                                new PythonTriple("黑盒测试", "包含", "等价类划分", 0.92),
                                new PythonTriple("黑盒测试", "包含", "边界值分析", 0.90)
                        ),
                        "",
                        true,
                        ""
                ));
        CaseRubricService service = new CaseRubricService(enhancer, null, new ObjectMapper());
        CasePromptResponse prompt = service.generateCase("stu-a", "黑盒测试");
        assertThat(prompt.available()).isTrue();
        assertThat(prompt.rubricDimensions()).hasSize(2);
        assertThat(prompt.maxTotalScore()).isEqualTo(55);

        assertThatThrownBy(() -> service.evaluate("stu-b", new EvaluateCaseRequest(prompt.promptId(), "尝试窃取他人评估")))
                .isInstanceOf(ResponseStatusException.class);

        EvaluateCaseResponse eval = service.evaluate("stu-a", new EvaluateCaseRequest(
                prompt.promptId(),
                "黑盒测试包含等价类划分，并且常结合边界值分析设计用例。"
        ));
        assertThat(eval.report().totalScore()).isEqualTo(55);
        assertThat(eval.coachingSource()).isEqualTo("RULE_FALLBACK");
    }
}
