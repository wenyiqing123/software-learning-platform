package edu.wfust.learning.ai;

import edu.wfust.learning.ai.FadedExampleModels.FadedGenerateRequest;
import edu.wfust.learning.ai.FadedExampleModels.FadedGenerateResponse;
import edu.wfust.learning.ai.FadedExampleModels.FadedVerifyRequest;
import edu.wfust.learning.ai.FadedExampleModels.FadedVerifyResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai/faded-example")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class FadedExampleController {

    private final FadedExampleService service;

    public FadedExampleController(FadedExampleService service) {
        this.service = service;
    }

    @PostMapping("/generate")
    public FadedGenerateResponse generate(@Valid @RequestBody FadedGenerateRequest request, Authentication auth) {
        return service.generate(userId(auth), request.topic());
    }

    @PostMapping("/verify")
    public FadedVerifyResponse verify(@Valid @RequestBody FadedVerifyRequest request, Authentication auth) {
        return service.verify(userId(auth), request);
    }

    private static String userId(Authentication auth) {
        return auth == null || auth.getName() == null ? "__anon__" : auth.getName().trim();
    }
}
