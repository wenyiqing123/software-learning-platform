package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.diagnosis.DiagnosisModels.FeynmanRecordRequest;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.FeynmanRecordResponse;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GoalSkillGapRequest;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GoalSkillGapResponse;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.LearnerScaffoldSignal;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.LearningPathwayResponse;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.RediagnosisReport;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学生端多源认知诊断、最简先修路径规划、费曼评估沉淀与再诊断闭环接口。
 */
@RestController
@RequestMapping("/api/diagnosis")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class CognitiveDiagnosisController {
    private final CognitiveDiagnosisService service;

    public CognitiveDiagnosisController(CognitiveDiagnosisService service) {
        this.service = service;
    }

    @PostMapping("/feynman-records")
    public FeynmanRecordResponse recordFeynman(
            Authentication authentication,
            @Valid @RequestBody FeynmanRecordRequest request
    ) {
        return service.recordFeynman(Long.parseLong(authentication.getName()), request);
    }

    @GetMapping("/learning-pathway")
    public LearningPathwayResponse learningPathway(
            Authentication authentication,
            @RequestParam(required = false) @Positive Long courseId,
            @RequestParam(defaultValue = "false") boolean refreshGuidance,
            @RequestHeader(value = "Authorization", required = false) String authorization
    ) {
        return service.learningPathway(
                Long.parseLong(authentication.getName()), courseId, refreshGuidance, authorization);
    }

    @PostMapping("/cycles/start")
    public LearningPathwayResponse startNewCycle(
            Authentication authentication,
            @RequestParam(required = false) @Positive Long courseId,
            @RequestHeader(value = "Authorization", required = false) String authorization
    ) {
        return service.startNewCycle(Long.parseLong(authentication.getName()), courseId, authorization);
    }

    @PostMapping("/cycles/{cycleId}/rediagnose")
    public RediagnosisReport rediagnose(
            Authentication authentication,
            @PathVariable @Positive long cycleId
    ) {
        return service.rediagnose(Long.parseLong(authentication.getName()), cycleId);
    }

    @GetMapping("/learner-scaffold-signal")
    public LearnerScaffoldSignal learnerScaffoldSignal(
            Authentication authentication,
            @RequestParam(required = false) @Size(max = 120) String focusEntity,
            @RequestParam(required = false) @Positive Long courseId
    ) {
        return service.learnerScaffoldSignal(Long.parseLong(authentication.getName()), focusEntity, courseId);
    }

    @PostMapping("/goal-pathway")
    public GoalSkillGapResponse goalPathway(
            Authentication authentication,
            @Valid @RequestBody GoalSkillGapRequest request
    ) {
        return service.planGoalSkillGap(Long.parseLong(authentication.getName()), request);
    }
}
