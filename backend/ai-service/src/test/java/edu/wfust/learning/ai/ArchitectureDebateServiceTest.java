package edu.wfust.learning.ai;

import edu.wfust.learning.ai.ArchitectureDebateModels.DebateVerdictRequest;
import edu.wfust.learning.ai.ArchitectureDebateModels.DebateVerdictResponse;
import edu.wfust.learning.ai.ArchitectureDebateModels.StartDebateRequest;
import edu.wfust.learning.ai.ArchitectureDebateModels.StartDebateResponse;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ArchitectureDebateServiceTest {

    @Test
    void startsDualPerspectiveDebateEnforcesOwnerAndScoresBalancedVerdict() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "黑盒测试",
                        List.of(),
                        List.of(new PythonTriple("黑盒测试", "包含", "等价类划分", 0.92)),
                        "",
                        true,
                        ""
                ));

        ArchitectureDebateService service = new ArchitectureDebateService(enhancer, null, new ObjectMapper());
        assertThat(service.listTopics()).hasSizeGreaterThanOrEqualTo(4);

        StartDebateResponse started = service.startDebate("stu-1",
                new StartDebateRequest("黑盒测试", "白盒测试", "测试策略权衡"));
        assertThat(started.advocate().roleName()).isEqualTo("方案倡导者");
        assertThat(started.reviewer().roleName()).isEqualTo("架构审查官");
        assertThat(started.advocate().evidenceTriples()).isNotEmpty();

        assertThatThrownBy(() -> service.submitVerdict("stu-2",
                new DebateVerdictRequest(started.debateId(), "黑盒测试与白盒测试结合")))
                .isInstanceOf(ResponseStatusException.class);

        DebateVerdictResponse verdict = service.submitVerdict("stu-1", new DebateVerdictRequest(
                started.debateId(),
                "我建议在需求验证阶段优先黑盒测试并应用等价类划分，在核心算法模块结合白盒测试，依据风险场景进行权衡。"
        ));
        assertThat(verdict.mentionsPro()).isTrue();
        assertThat(verdict.mentionsCon()).isTrue();
        assertThat(verdict.tradeOffScore()).isGreaterThanOrEqualTo(85);
    }
}
