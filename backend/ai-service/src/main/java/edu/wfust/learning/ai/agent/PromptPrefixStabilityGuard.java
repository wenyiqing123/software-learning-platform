package edu.wfust.learning.ai.agent;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 稳定系统提示词前缀校验与指纹计算工具（最大化本地 llama-server / Qwen KV Cache 前缀复用率）。
 */
public final class PromptPrefixStabilityGuard {
    private static final Pattern DYNAMIC_TIMESTAMP_PATTERN = Pattern.compile(
            "\\b20\\d{2}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}"
    );
    private static final Pattern DYNAMIC_UUID_PATTERN = Pattern.compile(
            "\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b"
    );

    private PromptPrefixStabilityGuard() {
    }

    /** 校验固定系统提示词前缀不包含易破坏 KV Cache 复用的时间戳或随机 UUID。 */
    public static boolean isStaticPrefixPure(String baseSystemPrompt) {
        if (baseSystemPrompt == null || baseSystemPrompt.isBlank()) {
            return false;
        }
        return !DYNAMIC_TIMESTAMP_PATTERN.matcher(baseSystemPrompt).find()
                && !DYNAMIC_UUID_PATTERN.matcher(baseSystemPrompt).find();
    }

    /** 基于固定系统提示词与排序后的可见工具名生成短指纹（前 16 位十六进制 SHA-256）。 */
    public static String computeStablePrefixHash(String baseSystemPrompt, Collection<String> activeToolNames) {
        List<String> sortedTools = activeToolNames == null
                ? List.of()
                : activeToolNames.stream()
                        .filter(name -> name != null && !name.isBlank())
                        .sorted()
                        .toList();
        String canonical = (baseSystemPrompt == null ? "" : baseSystemPrompt.strip())
                + "\n--TOOLS--\n"
                + String.join(",", sortedTools);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
