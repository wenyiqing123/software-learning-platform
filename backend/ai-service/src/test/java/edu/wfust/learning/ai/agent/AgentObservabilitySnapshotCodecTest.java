package edu.wfust.learning.ai.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentObservabilitySnapshotCodecTest {

    record SampleSnapshot(long totalRuns, String label) { }

    @Test
    void encodesAndDecodesWhileIgnoringUnknownLegacyFields() throws Exception {
        var codec = new AgentObservabilitySnapshotCodec(new ObjectMapper());
        String encoded = codec.encode(new SampleSnapshot(42L, "ok"));
        assertThat(encoded).contains("\"totalRuns\":42");

        SampleSnapshot decoded = codec.decode("{\"totalRuns\":99,\"label\":\"legacy\",\"extraField\":true}", SampleSnapshot.class);
        assertThat(decoded.totalRuns()).isEqualTo(99L);
        assertThat(decoded.label()).isEqualTo("legacy");
        assertThat(codec.decode("   ", SampleSnapshot.class)).isNull();
    }
}
