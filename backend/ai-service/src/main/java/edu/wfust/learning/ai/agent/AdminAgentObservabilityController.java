package edu.wfust.learning.ai.agent;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端原生「智能体观测台」接口：仅允许 ADMIN 访问去标识化运行指标、HITL 分布与最近追踪摘要。
 */
@RestController
@RequestMapping("/api/ai/admin/agent-observability")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAgentObservabilityController {
    private final AgentObservabilityStore observabilityStore;

    public AdminAgentObservabilityController(AgentObservabilityStore observabilityStore) {
        this.observabilityStore = observabilityStore;
    }

    @GetMapping("/overview")
    public AgentObservabilityModels.OverviewResponse overview(
            @RequestParam(name = "limit", defaultValue = "30") int limit
    ) {
        return observabilityStore.getOverview(limit);
    }
}
