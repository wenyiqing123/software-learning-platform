package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.eval.GoldenEvalHarnessService;
import edu.wfust.learning.ai.agent.eval.GoldenEvalModels.GoldenEvalEnvelope;
import edu.wfust.learning.ai.agent.eval.StudentSimulacraService;
import edu.wfust.learning.ai.agent.eval.StudentSimulacraService.SimulacraEnvelope;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端原生「智能体观测台」与「迹驱动离线黄金基准一键回归」接口：
 * 仅允许 ADMIN 访问去标识化运行指标、HITL 分布、最近追踪摘要与确定性模块黄金集回归报告。
 */
@RestController
@RequestMapping("/api/ai/admin/agent-observability")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAgentObservabilityController {
    private final AgentObservabilityStore observabilityStore;
    private final GoldenEvalHarnessService goldenEvalHarnessService;
    private final StudentSimulacraService studentSimulacraService;

    public AdminAgentObservabilityController(AgentObservabilityStore observabilityStore) {
        this(observabilityStore, new GoldenEvalHarnessService(), new StudentSimulacraService());
    }

    @Autowired
    public AdminAgentObservabilityController(
            AgentObservabilityStore observabilityStore,
            ObjectProvider<GoldenEvalHarnessService> goldenEvalProvider,
            ObjectProvider<StudentSimulacraService> simulacraProvider
    ) {
        this(
                observabilityStore,
                goldenEvalProvider == null ? new GoldenEvalHarnessService() : goldenEvalProvider.getIfAvailable(GoldenEvalHarnessService::new),
                simulacraProvider == null ? new StudentSimulacraService() : simulacraProvider.getIfAvailable(StudentSimulacraService::new)
        );
    }

    public AdminAgentObservabilityController(
            AgentObservabilityStore observabilityStore,
            GoldenEvalHarnessService goldenEvalHarnessService
    ) {
        this(observabilityStore, goldenEvalHarnessService, new StudentSimulacraService());
    }

    public AdminAgentObservabilityController(
            AgentObservabilityStore observabilityStore,
            GoldenEvalHarnessService goldenEvalHarnessService,
            StudentSimulacraService studentSimulacraService
    ) {
        this.observabilityStore = observabilityStore;
        this.goldenEvalHarnessService = goldenEvalHarnessService == null
                ? new GoldenEvalHarnessService()
                : goldenEvalHarnessService;
        this.studentSimulacraService = studentSimulacraService == null
                ? new StudentSimulacraService()
                : studentSimulacraService;
    }

    @GetMapping("/overview")
    public AgentObservabilityModels.OverviewResponse overview(
            @RequestParam(name = "limit", defaultValue = "30") int limit
    ) {
        return observabilityStore.getOverview(limit);
    }

    @GetMapping("/golden-eval/latest")
    public GoldenEvalEnvelope latestGoldenEval() {
        return goldenEvalHarnessService.getLatest();
    }

    @PostMapping("/golden-eval/run")
    public GoldenEvalEnvelope runGoldenEval() {
        return goldenEvalHarnessService.runEvaluation();
    }

    @GetMapping("/simulacra/latest")
    public SimulacraEnvelope latestSimulacra() {
        return studentSimulacraService.getLatest();
    }

    @PostMapping("/simulacra/run")
    public SimulacraEnvelope runSimulacra() {
        return studentSimulacraService.runSimulation();
    }
}
