package edu.wfust.learning.platform.evaluation;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/admin/evaluations")
@PreAuthorize("hasRole('ADMIN')")
public class EvaluationAdminController {
    private final EvaluationService service;
    public EvaluationAdminController(EvaluationService service){this.service=service;}
    @GetMapping("/summary") public List<EvaluationService.SummaryView> summary(@RequestParam(required=false) String conditionKey){return service.summary(conditionKey);}
    @GetMapping("/compare") public EvaluationInferenceEngine.ComparisonReport compare(@RequestParam String conditionA, @RequestParam String conditionB){return service.compare(conditionA, conditionB);}
    @GetMapping("/load-calibration")
    public CognitiveLoadCalibrationAnalyzer.LoadCalibrationReport loadCalibration(
            @RequestParam(required = false) String conditionKey) {
        return service.loadCalibration(conditionKey);
    }
    @GetMapping(value="/export",produces="text/csv;charset=UTF-8")
    public String export(@RequestParam(required=false) String conditionKey){
        return service.exportAnonymized(conditionKey);
    }
}
