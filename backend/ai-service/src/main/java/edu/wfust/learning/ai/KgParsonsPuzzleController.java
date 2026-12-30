package edu.wfust.learning.ai;

import edu.wfust.learning.ai.KgParsonsPuzzleModels.ParsonsGenerateRequest;
import edu.wfust.learning.ai.KgParsonsPuzzleModels.ParsonsGenerateResponse;
import edu.wfust.learning.ai.KgParsonsPuzzleModels.ParsonsVerifyRequest;
import edu.wfust.learning.ai.KgParsonsPuzzleModels.ParsonsVerifyResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai/parsons")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class KgParsonsPuzzleController {

    private final KgParsonsPuzzleService service;

    public KgParsonsPuzzleController(KgParsonsPuzzleService service) {
        this.service = service;
    }

    @PostMapping("/generate")
    public ParsonsGenerateResponse generate(
            @Valid @RequestBody ParsonsGenerateRequest request,
            Authentication auth
    ) {
        String userId = auth == null || auth.getName() == null ? "__anon__" : auth.getName().trim();
        return service.generate(userId, request);
    }

    @PostMapping("/verify")
    public ParsonsVerifyResponse verify(
            @Valid @RequestBody ParsonsVerifyRequest request,
            Authentication auth
    ) {
        String userId = auth == null || auth.getName() == null ? "__anon__" : auth.getName().trim();
        return service.verify(userId, request);
    }
}
