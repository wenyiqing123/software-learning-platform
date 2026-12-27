package edu.wfust.learning.common;

/**
 * CSV 安全转义工具（纯 JDK 21，零外部依赖）：
 * - 对非数值文本拦截 Excel / Calc 公式注入前缀（=, +, -, @, \t, \r），同时允许数值类型保持原样（如 -0.25）；
 * - 按 RFC 4180 转义双引号并处理逗号与换行符。
 */
public final class CsvSanitizer {
    private CsvSanitizer() {
    }

    public static String neutralizeFormula(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        if (isDangerousPrefix(raw.charAt(0))) {
            return "'" + raw;
        }
        int idx = 0;
        while (idx < raw.length() && isWhitespaceLike(raw.charAt(idx))) {
            idx++;
        }
        if (idx < raw.length() && isDangerousPrefix(raw.charAt(idx))) {
            return "'" + raw;
        }
        return raw;
    }

    private static boolean isWhitespaceLike(char ch) {
        return Character.isWhitespace(ch) || ch == '\u00A0' || ch == '\u3000';
    }

    public static String escapeCell(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Number number) {
            return safeNumberText(number);
        }
        String text = neutralizeFormula(String.valueOf(value)).replace("\"", "\"\"");
        if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return "\"" + text + "\"";
        }
        return text;
    }

    public static String quoteAlways(Object value) {
        if (value == null) {
            return "\"\"";
        }
        if (value instanceof Number number) {
            return "\"" + safeNumberText(number) + "\"";
        }
        String text = neutralizeFormula(String.valueOf(value)).replace("\"", "\"\"");
        return "\"" + text + "\"";
    }

    private static String safeNumberText(Number number) {
        if (number instanceof Double d && !Double.isFinite(d)) {
            return "";
        }
        if (number instanceof Float f && !Float.isFinite(f)) {
            return "";
        }
        return String.valueOf(number);
    }

    private static boolean isDangerousPrefix(char ch) {
        return ch == '=' || ch == '+' || ch == '-' || ch == '@' || ch == '\t' || ch == '\r' || ch == '\n';
    }
}
