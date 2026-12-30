package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.SrsAmbiguityClinicEvaluator.SrsEvaluationResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class SrsAmbiguityClinicModels {

    private SrsAmbiguityClinicModels() { }

    public record SrsEvaluateRequest(
            @NotBlank @Size(max = 64) String caseId,
            @NotNull @Size(max = 10) List<@NotBlank @Size(max = 48) String> selectedTags,
            @NotBlank @Size(min = 6, max = 1200) String rewriteText
    ) { }

    public record SrsEvaluateResponse(
            SrsEvaluationResult evaluation,
            boolean graphAvailable,
            List<String> groundedEvidence,
            String coachingNote
    ) { }
}
