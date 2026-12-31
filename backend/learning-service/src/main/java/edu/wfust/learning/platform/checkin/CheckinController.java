package edu.wfust.learning.platform.checkin;

import edu.wfust.learning.platform.checkin.CheckinModels.CheckinActionResponse;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinSummaryResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学生每日签到与学习徽章接口（无补签接口）。
 */
@RestController
@RequestMapping("/api/checkin")
@PreAuthorize("hasRole('STUDENT')")
public class CheckinController {
    private final CheckinService service;

    public CheckinController(CheckinService service) {
        this.service = service;
    }

    @GetMapping("/summary")
    public CheckinSummaryResponse summary(
            @RequestParam(required = false) String month,
            Authentication authentication
    ) {
        return service.getSummary(owner(authentication), month);
    }

    @PostMapping("/today")
    public CheckinActionResponse checkInToday(Authentication authentication) {
        return service.checkInToday(owner(authentication));
    }

    private long owner(Authentication authentication) {
        return Long.parseLong(authentication.getName());
    }
}
