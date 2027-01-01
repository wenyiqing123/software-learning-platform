package edu.wfust.learning.platform.studyplan;


import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/study-plans")
@PreAuthorize("hasRole('STUDENT')")
public class StudyPlanController {
    private final StudyPlanService service;
    public StudyPlanController(StudyPlanService service){this.service=service;}
    @GetMapping("/today") public StudyPlanService.PlanView today(Authentication auth){return service.today(owner(auth));}
    @GetMapping("/forecast") public StudyPlanService.ForecastView forecast(Authentication auth,@RequestParam(defaultValue="7") @Min(1) @Max(14) int days){
        return service.forecast(owner(auth),days);
    }
    @PostMapping public StudyPlanService.PlanView generate(Authentication auth,@Valid @RequestBody GenerateRequest request){
        return service.generate(owner(auth),request.budgetMinutes(),request.scheduleMode());
    }
    @PostMapping("/today/items") public StudyPlanService.AddItemResult addTodayItem(Authentication auth,@Valid @RequestBody AddItemPayload request){
        return service.addCustomItem(owner(auth),request.toRequest());
    }
    @PutMapping("/tasks/{taskId}") public StudyPlanService.PlanTaskView update(Authentication auth,@PathVariable Long taskId,@Valid @RequestBody TaskAction request){
        return service.updateTask(owner(auth),taskId,request.action());
    }
    private long owner(Authentication auth){return Long.parseLong(auth.getName());}
    public record GenerateRequest(
            @Min(5) @Max(240) int budgetMinutes,
            @Pattern(regexp = "BLOCKED|INTERLEAVED") String scheduleMode
    ) {
        public GenerateRequest(int budgetMinutes) {
            this(budgetMinutes, StudyPlanService.MODE_BLOCKED);
        }
    }
    public record AddItemPayload(
            @NotBlank @Pattern(regexp = "REVIEW|READING|PRACTICE") String type,
            @Min(1) Long targetId,
            @Min(1) Long knowledgePointId,
            @Min(5) @Max(60) Integer minutes,
            @Size(max = 260) String reason
    ) {
        StudyPlanService.AddItemRequest toRequest() {
            return new StudyPlanService.AddItemRequest(type, targetId, knowledgePointId, minutes, reason);
        }
    }
    public record TaskAction(@Pattern(regexp = "COMPLETE|SKIP") String action) { }
}
