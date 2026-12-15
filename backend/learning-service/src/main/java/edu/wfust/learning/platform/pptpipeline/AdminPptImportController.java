package edu.wfust.learning.platform.pptpipeline;

import edu.wfust.learning.common.AuthRevocationKeys;
import edu.wfust.learning.platform.pptpipeline.AdminPptImportPayloads.ImportCourseRequest;
import edu.wfust.learning.platform.pptpipeline.AdminPptImportPayloads.ImportCourseResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 管理端 PPT 智能建课入库接口：严格限制仅 ADMIN 角色调用（URL 级 + @PreAuthorize 双重守卫）。
 */
@RestController
@RequestMapping("/api/admin/ppt-pipeline")
@PreAuthorize("hasRole('ADMIN')")
public class AdminPptImportController {
    private final AdminPptImportService service;

    public AdminPptImportController(AdminPptImportService service) {
        this.service = service;
    }

    @PostMapping("/import-course")
    public ImportCourseResponse importCourse(
            Authentication authentication,
            @Valid @RequestBody ImportCourseRequest request
    ) {
        Long adminUserId = authentication == null ? null : AuthRevocationKeys.parsePositiveUserId(authentication.getName());
        if (adminUserId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "管理员登录状态无效，请重新登录");
        }
        return service.importCourse(adminUserId, request);
    }
}
