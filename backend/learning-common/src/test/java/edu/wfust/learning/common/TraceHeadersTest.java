package edu.wfust.learning.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TraceHeadersTest {

    @Test
    void preservesValidRequestIdAfterTrimming() {
        String traceId = TraceHeaders.sanitizeOrGenerate("  req-2026_11.30-abc  ");
        assertThat(traceId).isEqualTo("req-2026_11.30-abc");
    }

    @Test
    void generatesSafeTraceIdWhenBlankOversizedOrContainingInjectionChars() {
        assertThat(TraceHeaders.sanitizeOrGenerate(null)).matches("^[a-f0-9]{32}$");
        assertThat(TraceHeaders.sanitizeOrGenerate("   ")).matches("^[a-f0-9]{32}$");
        assertThat(TraceHeaders.sanitizeOrGenerate("abc\r\nforged: log")).matches("^[a-f0-9]{32}$");
        assertThat(TraceHeaders.sanitizeOrGenerate("x".repeat(65))).matches("^[a-f0-9]{32}$");
        assertThat(TraceHeaders.sanitizeOrGenerate("bad/char?query=1")).matches("^[a-f0-9]{32}$");
    }
}
