package edu.wfust.learning.platform.evaluation;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 三维主观认知负荷（ICL 内在 / ECL 外在 / GCL 关联，1–7 分）无迁移编解码器。
 * 复用 learning_evaluation_session.feedback 列前缀 [CL3D:ICL=x,ECL=y,GCL=z] 存储，
 * 匿名 CSV 导出仅读取数值列，严禁输出自由文本反馈。
 */
public final class CognitiveLoadCodec {
    private static final Pattern PREFIX_PATTERN = Pattern.compile("^\\[CL3D:ICL=([1-7]|-),ECL=([1-7]|-),GCL=([1-7]|-)\\]\\s*");

    private CognitiveLoadCodec() { }

    public record CognitiveLoad3D(Integer icl, Integer ecl, Integer gcl) {
        public static final CognitiveLoad3D EMPTY = new CognitiveLoad3D(null, null, null);

        public boolean hasAny() {
            return icl != null || ecl != null || gcl != null;
        }
    }

    public static String encode(Integer icl, Integer ecl, Integer gcl, String rawFeedback) {
        String clean = stripPrefix(rawFeedback);
        if (icl == null && ecl == null && gcl == null) {
            return clean;
        }
        String prefix = "[CL3D:ICL=" + formatScore(icl) + ",ECL=" + formatScore(ecl) + ",GCL=" + formatScore(gcl) + "]";
        return clean.isEmpty() ? prefix : prefix + " " + clean;
    }

    public static CognitiveLoad3D parse(String feedback) {
        if (feedback == null || feedback.isEmpty()) {
            return CognitiveLoad3D.EMPTY;
        }
        Matcher matcher = PREFIX_PATTERN.matcher(feedback);
        if (!matcher.find()) {
            return CognitiveLoad3D.EMPTY;
        }
        return new CognitiveLoad3D(
                parseScore(matcher.group(1)),
                parseScore(matcher.group(2)),
                parseScore(matcher.group(3))
        );
    }

    public static String stripPrefix(String feedback) {
        if (feedback == null) {
            return "";
        }
        String current = feedback.strip();
        while (!current.isEmpty()) {
            Matcher matcher = PREFIX_PATTERN.matcher(current);
            if (!matcher.find()) {
                break;
            }
            current = current.substring(matcher.end()).strip();
        }
        return current;
    }

    private static String formatScore(Integer value) {
        return value == null ? "-" : String.valueOf(value);
    }

    private static Integer parseScore(String token) {
        if (token == null || "-".equals(token)) {
            return null;
        }
        return Integer.valueOf(token);
    }
}
