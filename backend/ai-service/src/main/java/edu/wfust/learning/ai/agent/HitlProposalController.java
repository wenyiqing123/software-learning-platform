package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.HitlProposalModels.ApproveHitlRequest;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlDecisionResponse;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalView;
import edu.wfust.learning.ai.agent.HitlProposalModels.RejectHitlRequest;
import edu.wfust.learning.common.ErrorCodes;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.regex.Pattern;

/**
 * HITL 学习行动人工审批控制器：仅限学生访问自身提案（越权 403 / 匿名 401）。
 */
@RestController
@RequestMapping("/api/ai/hitl")
@PreAuthorize("hasRole('STUDENT')")
public class HitlProposalController {
    private static final Pattern PROPOSAL_ID_PATTERN = Pattern.compile("^hitl_[A-Za-z0-9_-]{6,64}$");

    private final HitlProposalService proposalService;

    public HitlProposalController(HitlProposalService proposalService) {
        this.proposalService = proposalService;
    }

    @GetMapping("/proposals")
    public List<HitlProposalView> listProposals(
            Authentication authentication,
            @RequestParam(required = false) String sessionId
    ) {
        String studentId = requireStudentId(authentication);
        if (sessionId != null && !sessionId.isBlank() && sessionId.trim().length() > 64) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "会话 ID 长度无效。", true);
        }
        return proposalService.listProposals(studentId, sessionId);
    }

    @PostMapping("/proposals/{proposalId}/approve")
    public HitlDecisionResponse approveProposal(
            Authentication authentication,
            @PathVariable String proposalId,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody(required = false) ApproveHitlRequest request
    ) {
        String studentId = requireStudentId(authentication);
        String validId = validateProposalId(proposalId);
        return proposalService.approve(studentId, validId, authorization, request);
    }

    @PostMapping("/proposals/{proposalId}/reject")
    public HitlDecisionResponse rejectProposal(
            Authentication authentication,
            @PathVariable String proposalId,
            @Valid @RequestBody(required = false) RejectHitlRequest request
    ) {
        String studentId = requireStudentId(authentication);
        String validId = validateProposalId(proposalId);
        return proposalService.reject(studentId, validId, request);
    }

    private static String validateProposalId(String proposalId) {
        if (proposalId == null || !PROPOSAL_ID_PATTERN.matcher(proposalId.trim()).matches()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "提案编号格式无效。", true);
        }
        return proposalId.trim();
    }

    private static String requireStudentId(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHORIZED, "请先登录后再确认学习行动建议。", true);
        }
        return authentication.getName().trim();
    }
}
