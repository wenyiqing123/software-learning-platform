package edu.wfust.learning.ai.agent.runtime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.agent.AclSafeRedisAgentStateStore;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * 生产 Redis 6/7 命令 ACL 兼容的三层上下文冷外存实现：
 * <ul>
 *     <li>严格仅使用单键 {@code GET} / {@code SET EX} / {@code DEL}，前缀锁定 {@code slp:as:offload:}；</li>
 *     <li>入库前强制经 {@link EvidenceAndAntiCheatMiddleware} 双重脱敏，严禁落盘系统提示词或标准答案；</li>
 *     <li>同时绑定 {@code userId + sessionId} 实现跨账号与跨会话物理隔离；</li>
 *     <li>单键值超出 {@code maxEntryBytes} 时安全溢出到隔离沙箱目录 {@code .ctx_offload/{user}/{session}/}；</li>
 *     <li>无 Redis 或故障时平滑退回有界内存 LRU 缓存，绝不拖垮主流程。</li>
 * </ul>
 */
public class AclSafeRedisContextOffloadStore implements ContextOffloadStore {
    private static final Logger log = LoggerFactory.getLogger(AclSafeRedisContextOffloadStore.class);
    private static final Pattern SAFE_ARTIFACT_ID = Pattern.compile("^[a-zA-Z0-9_-]{4,64}$");
    private static final int DEFAULT_MEMORY_LIMIT = 256;

    private final StringRedisTemplate redis;
    private final AgentScopeProperties properties;
    private final ObjectMapper objectMapper;
    private final Path offloadRoot;
    private final boolean useRedis;
    private final AtomicInteger seqGenerator = new AtomicInteger(0);
    private final ReentrantLock memoryLock = new ReentrantLock();
    private final Map<String, StoredRecord> memoryArtifacts;
    private final Map<String, List<String>> sessionIndex;

    public AclSafeRedisContextOffloadStore(StringRedisTemplate redis, AgentScopeProperties properties) {
        this.redis = redis;
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.objectMapper = new ObjectMapper();
        this.offloadRoot = Path.of(this.properties.getWorkspace().getBaseDir())
                .toAbsolutePath()
                .normalize()
                .resolve(".ctx_offload");
        String storeMode = this.properties.getSession().getStore();
        this.useRedis = redis != null && !"memory".equalsIgnoreCase(storeMode);
        int maxEntries = Math.max(DEFAULT_MEMORY_LIMIT, this.properties.getRuntime().getMaxMemoryRuns() * 2);
        this.memoryArtifacts = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, StoredRecord> eldest) {
                return size() > maxEntries;
            }
        };
        this.sessionIndex = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, List<String>> eldest) {
                return size() > maxEntries;
            }
        };
    }

    public static String resolveOwnerUserId(StudentRequestContext ctx) {
        if (ctx == null || ctx.userId() == null) {
            return "anon";
        }
        return AclSafeRedisAgentStateStore.sanitizeSegment(String.valueOf(ctx.userId()));
    }

    public static String resolveOwnerSessionId(StudentRequestContext ctx) {
        if (ctx == null) {
            return "ephemeral";
        }
        String raw = ctx.rawSessionId();
        if (raw == null || raw.isBlank()) {
            raw = ctx.runId();
        }
        return AclSafeRedisAgentStateStore.sanitizeSegment(raw);
    }

    public static boolean isSafeArtifactId(String artifactId) {
        return artifactId != null && SAFE_ARTIFACT_ID.matcher(artifactId.trim()).matches();
    }

    @Override
    public OffloadReceipt offload(String userId, String sessionId, String toolName, String rawOutput) {
        String safeUser = AclSafeRedisAgentStateStore.sanitizeSegment(userId);
        String safeSession = AclSafeRedisAgentStateStore.sanitizeSegment(sessionId);
        String safeTool = toolName == null || toolName.isBlank() ? "tool" : toolName.trim();

        String scrubbed = sanitizeOffloadText(rawOutput);
        int originalChars = scrubbed.length();
        int maxChars = properties.getRuntime().getOffloadMaxChars();
        boolean truncatedAtMax = originalChars > maxChars;
        String storedContent = truncatedAtMax ? safePrefix(scrubbed, maxChars) : scrubbed;

        String shortUuid = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String artifactId = "off-" + seqGenerator.incrementAndGet() + "-" + shortUuid;
        String preview = buildPreview(storedContent, properties.getRuntime().getOffloadPreviewChars());

        String backend = "memory";
        boolean writtenToDisk = false;
        String diskFilename = null;

        if (useRedis) {
            String key = buildRedisKey(safeUser, safeSession, artifactId);
            Duration ttl = properties.getSession().getTtl();
            int maxEntryBytes = properties.getSession().getMaxEntryBytes();
            OffloadEnvelope inlineEnvelope = new OffloadEnvelope(
                    artifactId, safeTool, safeUser, safeSession, storedContent.length(), storedContent, null, System.currentTimeMillis());
            String inlineJson = serializeEnvelope(inlineEnvelope);
            if (inlineJson != null && inlineJson.getBytes(StandardCharsets.UTF_8).length <= maxEntryBytes) {
                try {
                    redis.opsForValue().set(key, inlineJson, ttl);
                    backend = "redis";
                } catch (RuntimeException ex) {
                    log.warn("Context offload Redis SET failed, falling back to memory/disk: {}", ex.getMessage());
                }
            } else {
                // 单键值超过 ACL 保护上限：内容安全落盘于 {user}/{session} 隔离目录，Redis 仅存短指针
                diskFilename = artifactId + ".txt";
                writtenToDisk = writeDiskOverflow(safeUser, safeSession, diskFilename, storedContent);
                if (writtenToDisk) {
                    OffloadEnvelope pointerEnvelope = new OffloadEnvelope(
                            artifactId, safeTool, safeUser, safeSession, storedContent.length(), null, diskFilename, System.currentTimeMillis());
                    String ptrJson = serializeEnvelope(pointerEnvelope);
                    if (ptrJson != null) {
                        try {
                            redis.opsForValue().set(key, ptrJson, ttl);
                            backend = "redis+disk";
                        } catch (RuntimeException ex) {
                            log.warn("Context offload pointer Redis SET failed, keeping memory/disk: {}", ex.getMessage());
                            backend = "disk";
                        }
                    } else {
                        backend = "disk";
                    }
                }
            }
        }

        // 无 Redis 场景下，如果单条内容过大也可安全溢出磁盘，同时在内存保留可读副本（受 LRU 上限控制）
        if (!useRedis && storedContent.getBytes(StandardCharsets.UTF_8).length > properties.getSession().getMaxEntryBytes()) {
            diskFilename = artifactId + ".txt";
            writtenToDisk = writeDiskOverflow(safeUser, safeSession, diskFilename, storedContent);
            if (writtenToDisk) {
                backend = "memory+disk";
            }
        }

        long expiresAtEpochMs = System.currentTimeMillis() + properties.getSession().getTtl().toMillis();
        boolean redisStored = "redis".equals(backend) || "redis+disk".equals(backend);
        if (!redisStored) {
            recordInMemory(safeUser, safeSession, artifactId, safeTool, storedContent,
                    writtenToDisk ? diskFilename : null, backend, expiresAtEpochMs);
        } else {
            recordSessionIndexOnly(safeUser, safeSession, artifactId);
        }
        return new OffloadReceipt(
                artifactId,
                safeTool,
                originalChars,
                storedContent.length(),
                preview,
                truncatedAtMax,
                backend
        );
    }

    @Override
    public Optional<OffloadReadResult> readSlice(
            String userId,
            String sessionId,
            String artifactId,
            int offset,
            int limitChars
    ) {
        if (!isSafeArtifactId(artifactId)) {
            return Optional.empty();
        }
        String safeUser = AclSafeRedisAgentStateStore.sanitizeSegment(userId);
        String safeSession = AclSafeRedisAgentStateStore.sanitizeSegment(sessionId);
        String safeId = artifactId.trim();
        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.max(100, Math.min(8000, limitChars <= 0 ? 1800 : limitChars));

        if (useRedis) {
            String key = buildRedisKey(safeUser, safeSession, safeId);
            try {
                String rawJson = redis.opsForValue().get(key);
                if (rawJson != null && !rawJson.isBlank()) {
                    OffloadEnvelope env = objectMapper.readValue(rawJson, OffloadEnvelope.class);
                    if (env != null && safeUser.equals(env.userId()) && safeSession.equals(env.sessionId())) {
                        String fullText = env.inlineContent();
                        String sourceBackend = "redis";
                        if (fullText == null && env.diskFilename() != null) {
                            fullText = readDiskOverflow(safeUser, safeSession, env.diskFilename()).orElse(null);
                            sourceBackend = "redis+disk";
                        }
                        if (fullText != null) {
                            return Optional.of(sliceContent(safeId, env.toolName(), fullText, safeOffset, safeLimit, sourceBackend));
                        }
                    }
                }
            } catch (Exception ex) {
                log.warn("Context offload Redis GET/parse failed, falling back to memory: {}", ex.getMessage());
            }
        }

        StoredRecord mem = getFromMemory(safeUser, safeSession, safeId);
        if (mem != null) {
            String fullText = mem.content();
            if (fullText == null && mem.diskFilename() != null) {
                fullText = readDiskOverflow(safeUser, safeSession, mem.diskFilename()).orElse(null);
            }
            if (fullText != null) {
                return Optional.of(sliceContent(safeId, mem.toolName(), fullText, safeOffset, safeLimit, mem.backend()));
            }
        }
        return Optional.empty();
    }

    @Override
    public List<String> listArtifactIds(String userId, String sessionId) {
        String sessionComposite = compositeSessionKey(
                AclSafeRedisAgentStateStore.sanitizeSegment(userId),
                AclSafeRedisAgentStateStore.sanitizeSegment(sessionId));
        memoryLock.lock();
        try {
            List<String> ids = sessionIndex.get(sessionComposite);
            return ids == null ? List.of() : List.copyOf(ids);
        } finally {
            memoryLock.unlock();
        }
    }

    @Override
    public boolean deleteArtifact(String userId, String sessionId, String artifactId) {
        if (!isSafeArtifactId(artifactId)) {
            return false;
        }
        String safeUser = AclSafeRedisAgentStateStore.sanitizeSegment(userId);
        String safeSession = AclSafeRedisAgentStateStore.sanitizeSegment(sessionId);
        String safeId = artifactId.trim();
        boolean removed = false;

        if (useRedis) {
            String key = buildRedisKey(safeUser, safeSession, safeId);
            try {
                Boolean deleted = redis.delete(key);
                removed = Boolean.TRUE.equals(deleted);
            } catch (RuntimeException ex) {
                log.warn("Context offload Redis DEL failed: {}", ex.getMessage());
            }
        }

        memoryLock.lock();
        try {
            if (memoryArtifacts.remove(compositeItemKey(safeUser, safeSession, safeId)) != null) {
                removed = true;
            }
            List<String> list = sessionIndex.get(compositeSessionKey(safeUser, safeSession));
            if (list != null) {
                list.remove(safeId);
            }
        } finally {
            memoryLock.unlock();
        }

        deleteDiskOverflow(safeUser, safeSession, safeId + ".txt");
        return removed;
    }

    private String buildRedisKey(String safeUser, String safeSession, String safeId) {
        String prefix = properties.getSession().getKeyPrefix();
        if (prefix == null || prefix.isBlank() || !prefix.startsWith("slp:")) {
            prefix = "slp:as:";
        }
        if (!prefix.endsWith(":")) {
            prefix = prefix + ":";
        }
        return prefix + "offload:" + safeUser + ":" + safeSession + ":" + safeId;
    }

    private static String compositeSessionKey(String safeUser, String safeSession) {
        return safeUser + "::" + safeSession;
    }

    private static String compositeItemKey(String safeUser, String safeSession, String safeId) {
        return safeUser + "::" + safeSession + "::" + safeId;
    }

    private void recordInMemory(
            String safeUser,
            String safeSession,
            String artifactId,
            String toolName,
            String content,
            String diskFilename,
            String backend,
            long expiresAtEpochMs
    ) {
        String itemKey = compositeItemKey(safeUser, safeSession, artifactId);
        String sessKey = compositeSessionKey(safeUser, safeSession);
        memoryLock.lock();
        try {
            memoryArtifacts.put(itemKey, new StoredRecord(artifactId, toolName, content, diskFilename, backend, expiresAtEpochMs));
            List<String> ids = sessionIndex.computeIfAbsent(sessKey, k -> new ArrayList<>());
            ids.remove(artifactId);
            ids.add(artifactId);
        } finally {
            memoryLock.unlock();
        }
    }

    private void recordSessionIndexOnly(String safeUser, String safeSession, String artifactId) {
        String sessKey = compositeSessionKey(safeUser, safeSession);
        memoryLock.lock();
        try {
            List<String> ids = sessionIndex.computeIfAbsent(sessKey, k -> new ArrayList<>());
            ids.remove(artifactId);
            ids.add(artifactId);
        } finally {
            memoryLock.unlock();
        }
    }

    private StoredRecord getFromMemory(String safeUser, String safeSession, String artifactId) {
        String itemKey = compositeItemKey(safeUser, safeSession, artifactId);
        long now = System.currentTimeMillis();
        memoryLock.lock();
        try {
            StoredRecord found = memoryArtifacts.get(itemKey);
            if (found != null && found.expiresAtEpochMs() > 0L && now >= found.expiresAtEpochMs()) {
                memoryArtifacts.remove(itemKey);
                return null;
            }
            return found;
        } finally {
            memoryLock.unlock();
        }
    }

    private boolean writeDiskOverflow(String safeUser, String safeSession, String filename, String content) {
        try {
            long maxDiskBytes = Math.max(properties.getSession().getMaxEntryBytes() * 4L,
                    properties.getWorkspace().getMaxTotalBytes() / 2L);
            byte[] encoded = content.getBytes(StandardCharsets.UTF_8);
            if (encoded.length > maxDiskBytes) {
                return false;
            }
            pruneExpiredOrOversizedOffloadFiles(maxDiskBytes, encoded.length);
            Path sessionDir = resolveValidatedSessionDir(safeUser, safeSession);
            if (sessionDir == null) {
                return false;
            }
            Files.createDirectories(sessionDir);
            Path target = sessionDir.resolve(filename).normalize();
            if (!target.startsWith(sessionDir) || Files.isSymbolicLink(target)) {
                return false;
            }
            Files.write(target, encoded);
            return true;
        } catch (IOException ex) {
            log.warn("Context offload disk write failed for {}/{}/{}: {}", safeUser, safeSession, filename, ex.getMessage());
            return false;
        }
    }

    private void pruneExpiredOrOversizedOffloadFiles(long maxDiskBytes, long incomingBytes) {
        if (!Files.isDirectory(offloadRoot)) {
            return;
        }
        long cutoffMs = System.currentTimeMillis() - properties.getSession().getTtl().toMillis();
        List<Path> activeFiles = new ArrayList<>();
        long totalBytes = 0L;
        try (var stream = Files.walk(offloadRoot, 3)) {
            for (Path p : stream.toList()) {
                if (Files.isSymbolicLink(p) || !Files.isRegularFile(p)) {
                    continue;
                }
                long mtime = Files.getLastModifiedTime(p).toMillis();
                if (mtime < cutoffMs) {
                    Files.deleteIfExists(p);
                } else {
                    activeFiles.add(p);
                    totalBytes += Files.size(p);
                }
            }
            if (totalBytes + incomingBytes > maxDiskBytes) {
                activeFiles.sort((a, b) -> {
                    try {
                        return Files.getLastModifiedTime(a).compareTo(Files.getLastModifiedTime(b));
                    } catch (IOException ex) {
                        return 0;
                    }
                });
                for (Path victim : activeFiles) {
                    if (totalBytes + incomingBytes <= maxDiskBytes) {
                        break;
                    }
                    long size = Files.size(victim);
                    if (Files.deleteIfExists(victim)) {
                        totalBytes = Math.max(0L, totalBytes - size);
                    }
                }
            }
        } catch (IOException ex) {
            log.debug("Context offload disk prune skipped: {}", ex.getMessage());
        }
    }

    private Optional<String> readDiskOverflow(String safeUser, String safeSession, String filename) {
        if (filename == null || filename.isBlank() || filename.contains("/") || filename.contains("\\") || filename.contains("..")) {
            return Optional.empty();
        }
        try {
            Path sessionDir = resolveValidatedSessionDir(safeUser, safeSession);
            if (sessionDir == null || !Files.isDirectory(sessionDir)) {
                return Optional.empty();
            }
            Path target = sessionDir.resolve(filename).normalize();
            if (!target.startsWith(sessionDir) || Files.isSymbolicLink(target) || !Files.isRegularFile(target)) {
                return Optional.empty();
            }
            return Optional.of(Files.readString(target, StandardCharsets.UTF_8));
        } catch (IOException ex) {
            log.warn("Context offload disk read failed: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private void deleteDiskOverflow(String safeUser, String safeSession, String filename) {
        try {
            Path sessionDir = resolveValidatedSessionDir(safeUser, safeSession);
            if (sessionDir == null) {
                return;
            }
            Path target = sessionDir.resolve(filename).normalize();
            if (target.startsWith(sessionDir) && !Files.isSymbolicLink(target)) {
                Files.deleteIfExists(target);
            }
        } catch (IOException ignored) {
        }
    }

    private Path resolveValidatedSessionDir(String safeUser, String safeSession) {
        Path userDir = offloadRoot.resolve(safeUser).normalize();
        if (!userDir.startsWith(offloadRoot) || Files.isSymbolicLink(userDir)) {
            return null;
        }
        Path sessionDir = userDir.resolve(safeSession).normalize();
        if (!sessionDir.startsWith(userDir) || Files.isSymbolicLink(sessionDir)) {
            return null;
        }
        return sessionDir;
    }

    private static OffloadReadResult sliceContent(
            String artifactId,
            String toolName,
            String fullText,
            int offset,
            int limit,
            String backend
    ) {
        int total = fullText.length();
        int clampedStart = Math.min(offset, total);
        int clampedEnd = Math.min(total, clampedStart + limit);
        String chunk = fullText.substring(clampedStart, clampedEnd);
        boolean hasMore = clampedEnd < total;
        return new OffloadReadResult(artifactId, toolName, total, clampedStart, clampedEnd, chunk, hasMore, backend);
    }

    private static String sanitizeOffloadText(String rawOutput) {
        if (rawOutput == null || rawOutput.isEmpty()) {
            return "";
        }
        String clean = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(
                EvidenceAndAntiCheatMiddleware.scrubModelOutput(rawOutput));
        return clean == null ? "" : clean;
    }

    private static String buildPreview(String content, int previewChars) {
        if (content == null || content.isEmpty()) {
            return "";
        }
        int budget = Math.max(100, previewChars);
        if (content.length() <= budget) {
            return content;
        }
        int headLen = Math.max(60, (budget * 2) / 3);
        int tailLen = Math.max(30, budget - headLen);
        String head = safePrefix(content, headLen);
        String tail = safeSuffix(content, tailLen);
        return head + "\n...（已卸载中间 " + Math.max(0, content.length() - head.length() - tail.length())
                + " 字符至冷外存，按需调用 read_offloaded_context 读取）...\n" + tail;
    }

    private static String safePrefix(String text, int maxLen) {
        if (text.length() <= maxLen) {
            return text;
        }
        int end = maxLen;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, Math.max(0, end));
    }

    private static String safeSuffix(String text, int maxLen) {
        if (text.length() <= maxLen) {
            return text;
        }
        int start = Math.max(0, text.length() - maxLen);
        if (start < text.length() && Character.isLowSurrogate(text.charAt(start))) {
            start++;
        }
        return text.substring(start);
    }

    private String serializeEnvelope(OffloadEnvelope envelope) {
        try {
            return objectMapper.writeValueAsString(envelope);
        } catch (Exception ex) {
            log.warn("Failed to serialize offload envelope: {}", ex.getMessage());
            return null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record OffloadEnvelope(
            String artifactId,
            String toolName,
            String userId,
            String sessionId,
            int totalChars,
            String inlineContent,
            String diskFilename,
            long createdAtEpochMs
    ) {
    }

    private record StoredRecord(
            String artifactId,
            String toolName,
            String content,
            String diskFilename,
            String backend,
            long expiresAtEpochMs
    ) {
    }
}
