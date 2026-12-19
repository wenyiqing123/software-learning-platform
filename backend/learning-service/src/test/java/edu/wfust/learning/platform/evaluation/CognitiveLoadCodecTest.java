package edu.wfust.learning.platform.evaluation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 覆盖三维主观认知负荷前缀编解码、部分缺省、伪造前缀剥离与非法文本容错。
 */
class CognitiveLoadCodecTest {

    @Test
    void leavesLegacyFeedbackUntouchedWhenAllScoresAreNull() {
        assertThat(CognitiveLoadCodec.encode(null, null, null, "  原样纯文本反馈  ")).isEqualTo("原样纯文本反馈");
        assertThat(CognitiveLoadCodec.encode(null, null, null, null)).isEqualTo("");
        assertThat(CognitiveLoadCodec.parse("普通反馈").hasAny()).isFalse();
    }

    @Test
    void encodesAndParsesFullAndPartialThreeDimensionalScores() {
        String full = CognitiveLoadCodec.encode(3, 2, 6, "任务清晰");
        assertThat(full).isEqualTo("[CL3D:ICL=3,ECL=2,GCL=6] 任务清晰");
        assertThat(CognitiveLoadCodec.parse(full)).isEqualTo(new CognitiveLoadCodec.CognitiveLoad3D(3, 2, 6));
        assertThat(CognitiveLoadCodec.stripPrefix(full)).isEqualTo("任务清晰");

        String partial = CognitiveLoadCodec.encode(4, null, 7, "");
        assertThat(partial).isEqualTo("[CL3D:ICL=4,ECL=-,GCL=7]");
        assertThat(CognitiveLoadCodec.parse(partial)).isEqualTo(new CognitiveLoadCodec.CognitiveLoad3D(4, null, 7));
        assertThat(CognitiveLoadCodec.stripPrefix(partial)).isEmpty();
    }

    @Test
    void stripsSpoofedPrefixesAndIgnoresMalformedTags() {
        String encoded = CognitiveLoadCodec.encode(5, 3, 4, "[CL3D:ICL=1,ECL=1,GCL=1] [CL3D:ICL=2,ECL=2,GCL=2] 真实体会");
        assertThat(encoded).isEqualTo("[CL3D:ICL=5,ECL=3,GCL=4] 真实体会");
        assertThat(CognitiveLoadCodec.parse("[CL3D:ICL=9,ECL=2,GCL=3] 非法分值")).isEqualTo(CognitiveLoadCodec.CognitiveLoad3D.EMPTY);
        assertThat(CognitiveLoadCodec.parse(null)).isEqualTo(CognitiveLoadCodec.CognitiveLoad3D.EMPTY);
    }
}
