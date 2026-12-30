package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.KgParsonsPuzzleEngine.ParsonsStepBlock;
import edu.wfust.learning.common.pedagogy.KgParsonsPuzzleEngine.ParsonsVerifyResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class KgParsonsPuzzleModels {

    private KgParsonsPuzzleModels() { }

    public record ParsonsGenerateRequest(
            @NotBlank @Size(max = 80) String topic,
            @Size(max = 24) String difficulty
    ) { }

    public record ParsonsGenerateResponse(
            String sessionId,
            String topic,
            String difficulty,
            String source,
            boolean graphAvailable,
            String promptInstruction,
            List<ParsonsStepBlock> blocks,
            int expectedValidCount,
            int distractorCount,
            String academicNote
    ) { }

    public record ParsonsVerifyRequest(
            @NotBlank @Size(max = 64) String sessionId,
            @NotNull @Size(max = 12) List<@NotBlank @Size(max = 16) String> submittedStepIds
    ) { }

    public record ParsonsVerifyResponse(
            String sessionId,
            ParsonsVerifyResult verification,
            List<String> expectedOrderLabels
    ) { }

    public record StoredParsonsSession(
            String ownerUserId,
            String topic,
            List<String> expectedStepIds,
            Set<String> distractorStepIds,
            Map<String, String> stepLabelById
    ) { }
}
