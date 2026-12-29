package edu.wfust.learning.ai.agent.eval;

import edu.wfust.learning.ai.agent.eval.StudentSimulacraService.SimulacraEnvelope;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StudentSimulacraServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void runsSimulationPersistsSingleRedisKeyAndReadsCachedLatest() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-29T13:30:00Z"), ZoneOffset.UTC);

        StudentSimulacraService writer = new StudentSimulacraService(redis, new ObjectMapper(), fixedClock);
        SimulacraEnvelope ran = writer.runSimulation();

        assertThat(ran.available()).isTrue();
        assertThat(ran.report()).isNotNull();
        assertThat(ran.report().personaCount()).isEqualTo(4);
        assertThat(ran.report().armSummaries()).hasSize(3);
        assertThat(ran.report().latexTable()).contains("\\toprule", "\\bottomrule");
        verify(valueOps, times(1)).set(
                eq(StudentSimulacraService.CACHE_KEY),
                anyString(),
                eq(Duration.ofHours(24))
        );

        String savedJson = new ObjectMapper().writeValueAsString(ran.report());
        when(valueOps.get(StudentSimulacraService.CACHE_KEY)).thenReturn(savedJson);

        StudentSimulacraService reader = new StudentSimulacraService(redis, new ObjectMapper(), fixedClock);
        SimulacraEnvelope loaded = reader.getLatest();
        assertThat(loaded.available()).isTrue();
        assertThat(loaded.report().version()).isEqualTo(ran.report().version());
        assertThat(loaded.report().totalSimulatedTurns()).isEqualTo(48);
        verify(valueOps, times(1)).get(StudentSimulacraService.CACHE_KEY);
    }
}
