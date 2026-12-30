package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.BlackBoxTestLabEvaluator.BlackBoxEvaluationResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class BlackBoxTestLabModels {

    private BlackBoxTestLabModels() { }

    public record TestCaseInput(
            @NotBlank @Size(max = 120) String inputText,
            @Size(max = 160) String expectedBehavior
    ) { }

    public record BlackBoxEvaluateRequest(
            @NotBlank @Size(max = 64) String caseId,
            @NotNull @Size(max = 30) List<@Valid TestCaseInput> testCases
    ) { }

    public record BlackBoxEvaluateResponse(
            BlackBoxEvaluationResult evaluation,
            boolean graphAvailable,
            List<String> groundedEvidence,
            String coachingNote
    ) { }
}
