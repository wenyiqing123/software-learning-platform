package edu.wfust.learning.ai;

import edu.wfust.learning.ai.KgParsonsPuzzleModels.ParsonsGenerateRequest;
import edu.wfust.learning.ai.KgParsonsPuzzleModels.ParsonsVerifyRequest;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class KgParsonsPuzzleServiceTest {

    @Test
    void isolatesOwnershipAndVerifiesOrder() {
        AgentObservabilityStore obs = mock(AgentObservabilityStore.class);
        KgParsonsPuzzleService service = new KgParsonsPuzzleService(
                null, null, new ObjectMapper(), null, null, null, obs);

        var generated = service.generate("student-1", new ParsonsGenerateRequest("软件开发 V 模型", "STANDARD"));
        assertThat(generated.source()).isEqualTo("SE_TEMPLATE_FALLBACK");
        assertThat(generated.distractorCount()).isEqualTo(1);
        assertThat(generated.blocks()).hasSize(generated.expectedValidCount() + 1);

        // 跨学生访问返回 404
        assertThatThrownBy(() -> service.verify("student-2", new ParsonsVerifyRequest(generated.sessionId(), List.of("s1"))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404");

        var verified = service.verify("student-1", new ParsonsVerifyRequest(generated.sessionId(), List.of("s1", "s2", "s3", "s4", "s5", "s6")));
        assertThat(verified.verification().exactMatch()).isTrue();
        assertThat(verified.verification().score()).isEqualTo(100);
        verify(obs).recordPedagogyLabRun(eq("KG_PARSONS_PUZZLE"), eq("图谱 Parsons 拼装"), anyInt(), anyBoolean(), eq(false), anyLong());
    }
}
