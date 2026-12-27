package edu.wfust.learning.ai.agent.workspace;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.workspace.WorkspaceDiffGenerator.DiffResult;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceFileListResponse;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceFileRevision;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceFileView;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceSseEvent;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceWriteResult;
import edu.wfust.learning.common.ErrorCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 学习助手会话级隔离沙箱工作区文件服务：
 * - 严格锁定沙箱根目录 {baseDir}/{userId}/{sessionId}/，执行路径规范化与多级符号链接拒绝；
 * - 严格白名单扩展名（.md / .mmd / .csv / .txt）、单文件/单会话/全局磁盘配额与 TTL 定时/懒清理；
 * - 绑定会话所属学生 ID（Redis slp:as:ws:owner:{sessionId}，仅 GET/SET/DEL 白名单命令），跨用户访问 403；
 * - 写入前强制防系统提示词与测验标准答案泄露审查，精确补丁仅允许唯一匹配。
 */
@Service
public class SessionWorkspaceFileService {
    private static final Logger log = LoggerFactory.getLogger(SessionWorkspaceFileService.class);

    private static final Pattern SAFE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern SAFE_FILENAME_PATTERN = Pattern.compile(
            "^[\\u4e00-\\u9fa5A-Za-z0-9][\\u4e00-\\u9fa5A-Za-z0-9._-]{0,79}\\.(md|mmd|csv|txt)$"
    );
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".md", ".mmd", ".csv", ".txt");
    private static final Pattern FORBIDDEN_LEAK_CONTENT_PATTERN = Pattern.compile(
            "(EVIDENCE_SELECTION_V\\d+|GROUNDED_ANSWER_V\\d+|每条答案必须明确包含对应三元组|"
                    + "\"(?:answer_json|answerJson|correctOptions|correct_options|correctAnswer|correct_answer|standardExplanation|standard_explanation)\"\\s*:)",
            Pattern.CASE_INSENSITIVE
    );
    private static final int LOCK_STRIPES = 64;
    private static final long LAZY_CLEANUP_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final String DISK_META_FILENAME = ".slp-workspace-meta.json";
    private static final String DISK_META_TMP_FILENAME = ".slp-workspace-meta.json.tmp";

    private final AgentScopeProperties properties;
    private final StringRedisTemplate redis;
    private final Clock clock;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ReentrantLock[] lockStripes = new ReentrantLock[LOCK_STRIPES];
    private final Map<String, String> memoryOwners = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 1024;
        }
    });
    private final Map<String, SessionMetadata> memoryMeta = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, SessionMetadata> eldest) {
            return size() > 512;
        }
    });
    private final AtomicLong lastCleanupNanos = new AtomicLong(0L);

    @Autowired
    public SessionWorkspaceFileService(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider
    ) {
        this(properties, redisProvider == null ? null : redisProvider.getIfAvailable(), Clock.systemUTC());
    }

    public SessionWorkspaceFileService(
            AgentScopeProperties properties,
            StringRedisTemplate redis,
            Clock clock
    ) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.redis = redis;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        for (int i = 0; i < LOCK_STRIPES; i++) {
            lockStripes[i] = new ReentrantLock();
        }
    }

    public WorkspaceWriteResult writeFile(
            String userId,
            String rawSessionId,
            String filename,
            String content,
            String summary
    ) {
        requireEnabled();
        String normUser = normalizeUserId(userId);
        String normSession = normalizeSessionId(rawSessionId);
        String validFilename = validateFilename(filename);
        String cleanContent = sanitizeAndVerifyContent(content);
        byte[] utf8 = cleanContent.getBytes(StandardCharsets.UTF_8);

        AgentScopeProperties.Workspace cfg = workspaceConfig();
        if (utf8.length > cfg.getMaxFileBytes()) {
            throw new AiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "WORKSPACE_FILE_TOO_LARGE",
                    "单个学习产物大小不能超过 " + (cfg.getMaxFileBytes() / 1024) + " KB。", true);
        }
        String cleanSummary = sanitizeSummary(summary, "更新学习产物「" + validFilename + "」");

        lazyCleanupIfDue();
        ReentrantLock lock = stripeLock(normSession);
        lock.lock();
        try {
            claimOrVerifyOwnership(normUser, normSession);
            Path baseRoot = ensureSafeBaseDir(cfg);
            Path sessionDir = resolveSafeSessionDir(baseRoot, normUser, normSession, true);
            Path target = resolveSafeTargetFile(sessionDir, validFilename);

            boolean existed = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
            String previousContent = existed ? Files.readString(target, StandardCharsets.UTF_8) : "";
            long existingFileBytes = existed ? Files.size(target) : 0L;

            List<Path> currentFiles = listSafeFiles(sessionDir);
            if (!existed && currentFiles.size() >= cfg.getMaxFilesPerSession()) {
                throw new AiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "WORKSPACE_FILE_LIMIT_EXCEEDED",
                        "单个会话最多保存 " + cfg.getMaxFilesPerSession() + " 个学习产物，请覆写或精简已有文件。", true);
            }

            long currentSessionBytes = sumFilesSize(currentFiles);
            long projectedSessionBytes = currentSessionBytes - existingFileBytes + utf8.length;
            if (projectedSessionBytes > cfg.getMaxSessionBytes()) {
                throw new AiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "WORKSPACE_SESSION_QUOTA_EXCEEDED",
                        "当前会话工作区总容量已超出限制（" + (cfg.getMaxSessionBytes() / 1024) + " KB）。", true);
            }

            ensureGlobalQuotaForWrite(baseRoot, sessionDir, utf8.length - existingFileBytes, cfg);

            Files.write(target, utf8);
            touchSessionTimestamps(sessionDir, target);

            String action = existed ? "UPDATED" : "CREATED";
            DiffResult diff = WorkspaceDiffGenerator.generateUnifiedDiff(previousContent, cleanContent, 2);
            return recordMetadataAndBuildResult(
                    normUser, normSession, validFilename, utf8.length, cleanContent, cleanSummary, action, diff);
        } catch (IOException ioEx) {
            log.warn("Workspace write failed (user={}, session={}, file={}): {}", normUser, normSession, validFilename, ioEx.getMessage());
            throw new AiFailure(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.AI_INTERNAL_ERROR, "沙箱工作区文件写入失败，请稍后重试。", true);
        } finally {
            lock.unlock();
        }
    }

    public WorkspaceWriteResult patchFile(
            String userId,
            String rawSessionId,
            String filename,
            String targetSnippet,
            String replacementSnippet,
            String reason
    ) {
        requireEnabled();
        String normUser = normalizeUserId(userId);
        String normSession = normalizeSessionId(rawSessionId);
        String validFilename = validateFilename(filename);
        if (targetSnippet == null || targetSnippet.isEmpty()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "局部修订目标片段 targetSnippet 不能为空。", true);
        }
        String replacement = replacementSnippet == null ? "" : replacementSnippet;
        String cleanReason = sanitizeSummary(reason, "局部修订学习产物");

        lazyCleanupIfDue();
        AgentScopeProperties.Workspace cfg = workspaceConfig();
        ReentrantLock lock = stripeLock(normSession);
        lock.lock();
        try {
            verifyOwnershipForRead(normUser, normSession);
            Path baseRoot = ensureSafeBaseDir(cfg);
            Path sessionDir = resolveSafeSessionDir(baseRoot, normUser, normSession, false);
            if (!Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
                throw new AiFailure(HttpStatus.NOT_FOUND, "WORKSPACE_FILE_NOT_FOUND",
                        "目标文件「" + validFilename + "」不存在，请先使用 workspace_write_file 创建。", true);
            }
            Path target = resolveSafeTargetFile(sessionDir, validFilename);
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new AiFailure(HttpStatus.NOT_FOUND, "WORKSPACE_FILE_NOT_FOUND",
                        "目标文件「" + validFilename + "」不存在，请先使用 workspace_write_file 创建。", true);
            }

            String current = Files.readString(target, StandardCharsets.UTF_8);
            int matchCount = countExactMatches(current, targetSnippet);
            if (matchCount == 0) {
                throw new AiFailure(HttpStatus.BAD_REQUEST, "WORKSPACE_PATCH_TARGET_NOT_FOUND",
                        "未在「" + validFilename + "」中找到完全匹配的目标片段，请先读取全文确认准确上下文后重试。", true);
            }
            if (matchCount > 1) {
                throw new AiFailure(HttpStatus.BAD_REQUEST, "WORKSPACE_PATCH_AMBIGUOUS",
                        "目标片段在「" + validFilename + "」中出现 " + matchCount + " 次，请补充更长上下文以确保唯一匹配。", true);
            }

            int idx = current.indexOf(targetSnippet);
            String patchedRaw = current.substring(0, idx)
                    + replacement
                    + current.substring(idx + targetSnippet.length());
            String nextContent = sanitizeAndVerifyContent(patchedRaw);
            byte[] utf8 = nextContent.getBytes(StandardCharsets.UTF_8);
            if (utf8.length > cfg.getMaxFileBytes()) {
                throw new AiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "WORKSPACE_FILE_TOO_LARGE",
                        "修订后文件大小超过上限（" + (cfg.getMaxFileBytes() / 1024) + " KB）。", true);
            }

            long oldBytes = Files.size(target);
            List<Path> currentFiles = listSafeFiles(sessionDir);
            long projectedSessionBytes = sumFilesSize(currentFiles) - oldBytes + utf8.length;
            if (projectedSessionBytes > cfg.getMaxSessionBytes()) {
                throw new AiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "WORKSPACE_SESSION_QUOTA_EXCEEDED",
                        "修订后当前会话工作区总容量超过上限（" + (cfg.getMaxSessionBytes() / 1024) + " KB）。", true);
            }

            ensureGlobalQuotaForWrite(baseRoot, sessionDir, utf8.length - oldBytes, cfg);
            claimOrVerifyOwnership(normUser, normSession);

            Files.write(target, utf8);
            touchSessionTimestamps(sessionDir, target);

            DiffResult diff = WorkspaceDiffGenerator.generateUnifiedDiff(current, nextContent, 2);
            return recordMetadataAndBuildResult(
                    normUser, normSession, validFilename, utf8.length, nextContent, cleanReason, "PATCHED", diff);
        } catch (IOException ioEx) {
            log.warn("Workspace patch failed (user={}, session={}, file={}): {}", normUser, normSession, validFilename, ioEx.getMessage());
            throw new AiFailure(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.AI_INTERNAL_ERROR, "沙箱工作区局部修订失败。", true);
        } finally {
            lock.unlock();
        }
    }

    public String readFile(String userId, String rawSessionId, String filename) {
        requireEnabled();
        String normUser = normalizeUserId(userId);
        String normSession = normalizeSessionId(rawSessionId);
        String validFilename = validateFilename(filename);

        AgentScopeProperties.Workspace cfg = workspaceConfig();
        verifyOwnershipForRead(normUser, normSession);
        try {
            Path baseRoot = ensureSafeBaseDir(cfg);
            Path sessionDir = resolveSafeSessionDir(baseRoot, normUser, normSession, false);
            if (!Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
                throw new AiFailure(HttpStatus.NOT_FOUND, "WORKSPACE_FILE_NOT_FOUND",
                        "当前会话尚未创建学习产物「" + validFilename + "」。", true);
            }
            Path target = resolveSafeTargetFile(sessionDir, validFilename);
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new AiFailure(HttpStatus.NOT_FOUND, "WORKSPACE_FILE_NOT_FOUND",
                        "当前会话中不存在文件「" + validFilename + "」。", true);
            }
            return Files.readString(target, StandardCharsets.UTF_8);
        } catch (IOException ioEx) {
            throw new AiFailure(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.AI_INTERNAL_ERROR, "读取沙箱文件失败。", true);
        }
    }

    public byte[] readDownloadBytes(String userId, String rawSessionId, String filename) {
        return readFile(userId, rawSessionId, filename).getBytes(StandardCharsets.UTF_8);
    }

    public WorkspaceFileListResponse listFiles(String userId, String rawSessionId) {
        requireEnabled();
        String normUser = normalizeUserId(userId);
        String normSession = normalizeSessionId(rawSessionId);

        AgentScopeProperties.Workspace cfg = workspaceConfig();
        verifyOwnershipForRead(normUser, normSession);
        try {
            Path baseRoot = ensureSafeBaseDir(cfg);
            Path sessionDir = resolveSafeSessionDir(baseRoot, normUser, normSession, false);
            return buildFileListResponse(normUser, normSession, sessionDir, cfg);
        } catch (IOException ioEx) {
            throw new AiFailure(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.AI_INTERNAL_ERROR, "读取沙箱文件列表失败。", true);
        }
    }

    public WorkspaceFileListResponse deleteFile(String userId, String rawSessionId, String filename) {
        requireEnabled();
        String normUser = normalizeUserId(userId);
        String normSession = normalizeSessionId(rawSessionId);
        String validFilename = validateFilename(filename);

        AgentScopeProperties.Workspace cfg = workspaceConfig();
        ReentrantLock lock = stripeLock(normSession);
        lock.lock();
        try {
            String existingOwner = readSessionOwner(normSession);
            if (existingOwner != null && !existingOwner.equals(normUser)) {
                throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "无权删除其他学生的会话学习产物。", true);
            }
            Path baseRoot = ensureSafeBaseDir(cfg);
            Path sessionDir = resolveSafeSessionDir(baseRoot, normUser, normSession, false);
            if (!Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
                throw new AiFailure(HttpStatus.NOT_FOUND, "WORKSPACE_FILE_NOT_FOUND",
                        "当前会话尚未创建学习产物「" + validFilename + "」。", true);
            }
            Path target = resolveSafeTargetFile(sessionDir, validFilename);
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new AiFailure(HttpStatus.NOT_FOUND, "WORKSPACE_FILE_NOT_FOUND",
                        "当前会话中不存在文件「" + validFilename + "」。", true);
            }

            Files.deleteIfExists(target);
            List<Path> remainingFiles = listSafeFiles(sessionDir);
            if (remainingFiles.isEmpty()) {
                deleteSessionMeta(normUser, normSession);
                deleteDiskMetaFiles(sessionDir);
                deleteDirectoryIfEmpty(sessionDir);
                deleteDirectoryIfEmpty(sessionDir.getParent());
                return new WorkspaceFileListResponse(
                        normSession, 0L, 0, cfg.getMaxFilesPerSession(), cfg.getMaxSessionBytes(), List.of());
            }

            SessionMetadata existingMeta = loadSessionMeta(normUser, normSession);
            if (existingMeta != null && existingMeta.files() != null && existingMeta.files().containsKey(validFilename)) {
                Map<String, FileMetadata> mutableFiles = new LinkedHashMap<>(existingMeta.files());
                mutableFiles.remove(validFilename);
                saveSessionMeta(normUser, normSession, new SessionMetadata(mutableFiles));
            }
            touchSessionTimestamps(sessionDir, null);
            return buildFileListResponse(normUser, normSession, sessionDir, cfg);
        } catch (IOException ioEx) {
            log.warn("Workspace delete failed (user={}, session={}, file={}): {}", normUser, normSession, validFilename, ioEx.getMessage());
            throw new AiFailure(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.AI_INTERNAL_ERROR, "删除沙箱文件失败。", true);
        } finally {
            lock.unlock();
        }
    }

    public WorkspaceFileListResponse deleteSessionWorkspace(String userId, String rawSessionId) {
        requireEnabled();
        String normUser = normalizeUserId(userId);
        String normSession = normalizeSessionId(rawSessionId);

        AgentScopeProperties.Workspace cfg = workspaceConfig();
        ReentrantLock lock = stripeLock(normSession);
        lock.lock();
        try {
            String existingOwner = readSessionOwner(normSession);
            if (existingOwner != null && !existingOwner.equals(normUser)) {
                throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "无权清空其他学生的会话学习工作区。", true);
            }
            Path baseRoot = ensureSafeBaseDir(cfg);
            Path sessionDir = resolveSafeSessionDir(baseRoot, normUser, normSession, false);
            if (Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
                deleteDirectoryRecursively(sessionDir);
                deleteDirectoryIfEmpty(sessionDir.getParent());
            }
            deleteSessionMeta(normUser, normSession);
            deleteSessionOwner(normSession);
            return new WorkspaceFileListResponse(
                    normSession, 0L, 0, cfg.getMaxFilesPerSession(), cfg.getMaxSessionBytes(), List.of());
        } catch (IOException ioEx) {
            log.warn("Workspace session cleanup failed (user={}, session={}): {}", normUser, normSession, ioEx.getMessage());
            throw new AiFailure(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.AI_INTERNAL_ERROR, "清空会话工作区失败。", true);
        } finally {
            lock.unlock();
        }
    }

    private WorkspaceFileListResponse buildFileListResponse(
            String normUser,
            String normSession,
            Path sessionDir,
            AgentScopeProperties.Workspace cfg
    ) throws IOException {
        if (!Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
            return new WorkspaceFileListResponse(
                    normSession, 0L, 0, cfg.getMaxFilesPerSession(), cfg.getMaxSessionBytes(), List.of());
        }

        List<Path> files = listSafeFiles(sessionDir);
        SessionMetadata meta = loadSessionMeta(normUser, normSession);
        Map<String, FileMetadata> fileMetaMap = meta == null ? Map.of() : meta.files();

        List<WorkspaceFileView> views = new ArrayList<>(files.size());
        long totalBytes = 0L;
        for (Path file : files) {
            String name = file.getFileName().toString();
            long size = Files.size(file);
            totalBytes += size;
            String content = Files.readString(file, StandardCharsets.UTF_8);
            String updatedAt = Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().toString();
            FileMetadata fm = fileMetaMap.get(name);
            List<WorkspaceFileRevision> revisions = fm == null ? List.of() : fm.revisions();
            WorkspaceFileRevision latest = revisions.isEmpty() ? null : revisions.getLast();
            views.add(new WorkspaceFileView(
                    name,
                    extractExtension(name),
                    size,
                    fm != null ? fm.revision() : 1,
                    latest != null ? latest.summary() : "会话学习产物",
                    content,
                    latest != null ? latest.diffPreview() : "",
                    latest != null ? latest.addedLines() : 0,
                    latest != null ? latest.removedLines() : 0,
                    revisions,
                    latest != null ? latest.updatedAt() : updatedAt
            ));
        }
        views.sort(Comparator.comparing(WorkspaceFileView::updatedAt).reversed());
        return new WorkspaceFileListResponse(
                normSession, totalBytes, views.size(), cfg.getMaxFilesPerSession(), cfg.getMaxSessionBytes(), views);
    }

    /**
     * 清理超过 TTL 未活跃的会话沙箱目录，防止磁盘占用持续增长。
     */
    public int cleanupExpiredSessions() {
        AgentScopeProperties.Workspace cfg = workspaceConfig();
        Path baseRoot = Path.of(cfg.getBaseDir()).toAbsolutePath().normalize();
        if (!Files.exists(baseRoot, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(baseRoot)) {
            return 0;
        }
        Instant cutoff = clock.instant().minus(cfg.getTtl());
        int removed = 0;
        try (Stream<Path> users = Files.list(baseRoot)) {
            for (Path userDir : users.toList()) {
                if (!Files.isDirectory(userDir, LinkOption.NOFOLLOW_LINKS)
                        || Files.isSymbolicLink(userDir)
                        || ".ctx_offload".equals(userDir.getFileName().toString())) {
                    continue;
                }
                try (Stream<Path> sessions = Files.list(userDir)) {
                    for (Path sessionDir : sessions.toList()) {
                        if (!Files.isDirectory(sessionDir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(sessionDir)) {
                            continue;
                        }
                        Instant lastActive = resolveSessionLastModified(sessionDir);
                        if (lastActive.isBefore(cutoff)) {
                            deleteDirectoryRecursively(sessionDir);
                            String sessName = sessionDir.getFileName().toString();
                            memoryOwners.remove(sessName);
                            removed++;
                        }
                    }
                }
                deleteDirectoryIfEmpty(userDir);
            }
        } catch (IOException ex) {
            log.debug("Workspace TTL cleanup warning: {}", ex.getMessage());
        }
        return removed;
    }

    private void lazyCleanupIfDue() {
        if (!workspaceConfig().isExpireByTtl()) {
            return;
        }
        long now = System.nanoTime();
        long prev = lastCleanupNanos.get();
        if (now - prev >= LAZY_CLEANUP_INTERVAL_NANOS && lastCleanupNanos.compareAndSet(prev, now)) {
            cleanupExpiredSessions();
        }
    }

    private void ensureGlobalQuotaForWrite(
            Path baseRoot,
            Path activeSessionDir,
            long additionalBytes,
            AgentScopeProperties.Workspace cfg
    ) throws IOException {
        if (additionalBytes <= 0L) {
            return;
        }
        long total = measureGlobalSandboxBytes(baseRoot);
        if (total + additionalBytes <= cfg.getMaxTotalBytes()) {
            return;
        }
        cleanupExpiredSessions();
        total = measureGlobalSandboxBytes(baseRoot);
        if (total + additionalBytes <= cfg.getMaxTotalBytes()) {
            return;
        }
        // 仍然超出全局容量时，按最近访问时间淘汰最旧的非当前会话目录
        List<SessionDiskEntry> candidates = listAllSessionDirsByMtime(baseRoot, activeSessionDir);
        for (SessionDiskEntry entry : candidates) {
            if (total + additionalBytes <= cfg.getMaxTotalBytes()) {
                break;
            }
            deleteDirectoryRecursively(entry.dir());
            deleteDirectoryIfEmpty(entry.dir().getParent());
            memoryOwners.remove(entry.dir().getFileName().toString());
            total = Math.max(0L, total - entry.bytes());
        }
        if (total + additionalBytes > cfg.getMaxTotalBytes()) {
            throw new AiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "WORKSPACE_GLOBAL_QUOTA_EXCEEDED",
                    "工作区全局存储配额已满，请精简当前会话文件后重试。", true);
        }
    }

    private WorkspaceWriteResult recordMetadataAndBuildResult(
            String normUser,
            String normSession,
            String validFilename,
            long sizeBytes,
            String content,
            String summary,
            String action,
            DiffResult diff
    ) {
        String nowIso = clock.instant().toString();
        SessionMetadata existing = loadSessionMeta(normUser, normSession);
        Map<String, FileMetadata> mutableFiles = new LinkedHashMap<>(
                existing != null && existing.files() != null ? existing.files() : Map.of());
        FileMetadata prevFile = mutableFiles.get(validFilename);
        int nextRevision = prevFile == null ? 1 : prevFile.revision() + 1;
        List<WorkspaceFileRevision> revisions = new ArrayList<>(prevFile == null ? List.of() : prevFile.revisions());
        WorkspaceFileRevision newRev = new WorkspaceFileRevision(
                nextRevision,
                action,
                summary,
                diff.unifiedDiff(),
                diff.addedLines(),
                diff.removedLines(),
                nowIso
        );
        revisions.add(newRev);
        int maxRevs = workspaceConfig().getMaxRevisionsPerFile();
        while (revisions.size() > maxRevs) {
            revisions.removeFirst();
        }
        mutableFiles.put(validFilename, new FileMetadata(nextRevision, List.copyOf(revisions)));
        saveSessionMeta(normUser, normSession, new SessionMetadata(mutableFiles));

        WorkspaceFileView view = new WorkspaceFileView(
                validFilename,
                extractExtension(validFilename),
                sizeBytes,
                nextRevision,
                summary,
                content,
                newRev.diffPreview(),
                newRev.addedLines(),
                newRev.removedLines(),
                List.copyOf(revisions),
                nowIso
        );
        WorkspaceSseEvent sse = new WorkspaceSseEvent(
                normSession,
                validFilename,
                action,
                nextRevision,
                sizeBytes,
                summary,
                newRev.diffPreview(),
                newRev.addedLines(),
                newRev.removedLines(),
                nowIso
        );
        return new WorkspaceWriteResult(view, sse);
    }

    private void verifyOwnershipForRead(String userId, String sessionId) {
        String existingOwner = readSessionOwner(sessionId);
        if (existingOwner != null && !existingOwner.equals(userId)) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "无权访问其他学生的会话学习产物。", true);
        }
    }

    private void claimOrVerifyOwnership(String userId, String sessionId) {
        String existing = readSessionOwner(sessionId);
        if (existing != null) {
            if (!existing.equals(userId)) {
                throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "无权修改其他学生的会话学习产物。", true);
            }
            refreshOwnerTtl(userId, sessionId);
            return;
        }
        if (redis != null) {
            try {
                Boolean claimed = redis.opsForValue().setIfAbsent(ownerKey(sessionId), userId, workspaceConfig().getTtl());
                if (Boolean.FALSE.equals(claimed)) {
                    String current = redis.opsForValue().get(ownerKey(sessionId));
                    if (current != null && !current.isBlank() && !current.equals(userId)) {
                        throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "无权修改其他学生的会话学习产物。", true);
                    }
                }
                memoryOwners.put(sessionId, userId);
                return;
            } catch (AiFailure known) {
                throw known;
            } catch (RuntimeException ex) {
                log.debug("Redis workspace owner lock fallback to memory: {}", ex.getMessage());
            }
        }
        synchronized (memoryOwners) {
            String prev = memoryOwners.get(sessionId);
            if (prev != null && !prev.equals(userId)) {
                throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "无权修改其他学生的会话学习产物。", true);
            }
            memoryOwners.put(sessionId, userId);
        }
    }

    private void refreshOwnerTtl(String userId, String sessionId) {
        memoryOwners.put(sessionId, userId);
        if (redis == null) {
            return;
        }
        try {
            redis.opsForValue().set(ownerKey(sessionId), userId, workspaceConfig().getTtl());
        } catch (RuntimeException ignored) {
            // Redis 瞬时异常不阻断既有沙箱读写
        }
    }

    private String readSessionOwner(String sessionId) {
        if (redis != null) {
            try {
                String remote = redis.opsForValue().get(ownerKey(sessionId));
                if (remote != null && !remote.isBlank()) {
                    memoryOwners.put(sessionId, remote.trim());
                    return remote.trim();
                }
            } catch (RuntimeException ex) {
                log.debug("Redis workspace owner read fallback to memory: {}", ex.getMessage());
            }
        }
        String memOwner = memoryOwners.get(sessionId);
        if (memOwner != null && !memOwner.isBlank()) {
            return memOwner;
        }
        String diskOwner = findDiskOwner(sessionId);
        if (diskOwner != null) {
            refreshOwnerTtl(diskOwner, sessionId);
        }
        return diskOwner;
    }

    private void deleteSessionOwner(String sessionId) {
        memoryOwners.remove(sessionId);
        if (redis == null) {
            return;
        }
        try {
            redis.delete(ownerKey(sessionId));
        } catch (RuntimeException ex) {
            log.debug("Redis workspace owner delete fallback to memory only: {}", ex.getMessage());
        }
    }

    private SessionMetadata loadSessionMeta(String userId, String sessionId) {
        String memKey = userId + ":" + sessionId;
        if (redis != null) {
            try {
                String raw = redis.opsForValue().get(metaKey(userId, sessionId));
                if (raw != null && !raw.isBlank()) {
                    SessionMetadata parsed = jsonMapper.readValue(raw, SessionMetadata.class);
                    if (parsed != null) {
                        memoryMeta.put(memKey, parsed);
                        return parsed;
                    }
                }
            } catch (Exception ex) {
                log.debug("Redis workspace meta read fallback to memory: {}", ex.getMessage());
            }
        }
        SessionMetadata cached = memoryMeta.get(memKey);
        if (cached != null) {
            return cached;
        }
        SessionMetadata diskMeta = loadSessionMetaFromDisk(userId, sessionId);
        if (diskMeta != null) {
            memoryMeta.put(memKey, diskMeta);
            cacheSessionMetaInRedis(userId, sessionId, diskMeta);
        }
        return diskMeta;
    }

    private void saveSessionMeta(String userId, String sessionId, SessionMetadata metadata) {
        String memKey = userId + ":" + sessionId;
        memoryMeta.put(memKey, metadata);
        persistSessionMetaToDisk(userId, sessionId, metadata);
        cacheSessionMetaInRedis(userId, sessionId, metadata);
    }

    private void cacheSessionMetaInRedis(String userId, String sessionId, SessionMetadata metadata) {
        if (redis == null) {
            return;
        }
        try {
            String raw = jsonMapper.writeValueAsString(metadata);
            redis.opsForValue().set(metaKey(userId, sessionId), raw, workspaceConfig().getTtl());
        } catch (Exception ex) {
            log.debug("Redis workspace meta save fallback to memory only: {}", ex.getMessage());
        }
    }

    private String findDiskOwner(String sessionId) {
        try {
            AgentScopeProperties.Workspace cfg = workspaceConfig();
            Path baseRoot = Path.of(cfg.getBaseDir()).toAbsolutePath().normalize();
            if (!Files.exists(baseRoot, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(baseRoot)) {
                return null;
            }
            try (Stream<Path> users = Files.list(baseRoot)) {
                for (Path userDir : users.toList()) {
                    if (!Files.isDirectory(userDir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(userDir)) {
                        continue;
                    }
                    String dirUserId = userDir.getFileName().toString();
                    if (!SAFE_ID_PATTERN.matcher(dirUserId).matches()) {
                        continue;
                    }
                    Path sessDir = userDir.resolve(sessionId).normalize();
                    if (!sessDir.startsWith(userDir) || !userDir.equals(sessDir.getParent())) {
                        continue;
                    }
                    if (!Files.isDirectory(sessDir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(sessDir)) {
                        continue;
                    }
                    Path metaFile = sessDir.resolve(DISK_META_FILENAME).normalize();
                    if (Files.exists(metaFile, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(metaFile)) {
                        try {
                            PersistedSessionMetadata persisted = jsonMapper.readValue(
                                    Files.readString(metaFile, StandardCharsets.UTF_8), PersistedSessionMetadata.class);
                            if (persisted != null && persisted.ownerUserId() != null
                                    && SAFE_ID_PATTERN.matcher(persisted.ownerUserId().trim()).matches()) {
                                return persisted.ownerUserId().trim();
                            }
                        } catch (Exception ignored) {
                            // 磁盘元数据损坏时退回目录所有者校验
                        }
                        return dirUserId;
                    }
                    if (!listSafeFiles(sessDir).isEmpty()) {
                        return dirUserId;
                    }
                }
            }
        } catch (IOException ex) {
            log.debug("Disk workspace owner lookup skipped (session={}): {}", sessionId, ex.getMessage());
        }
        return null;
    }

    private SessionMetadata loadSessionMetaFromDisk(String userId, String sessionId) {
        try {
            AgentScopeProperties.Workspace cfg = workspaceConfig();
            Path baseRoot = Path.of(cfg.getBaseDir()).toAbsolutePath().normalize();
            if (!Files.exists(baseRoot, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(baseRoot)) {
                return null;
            }
            Path sessionDir = resolveSafeSessionDir(baseRoot, userId, sessionId, false);
            if (!Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            Path metaFile = sessionDir.resolve(DISK_META_FILENAME).normalize();
            if (!metaFile.startsWith(sessionDir)
                    || !Files.exists(metaFile, LinkOption.NOFOLLOW_LINKS)
                    || Files.isSymbolicLink(metaFile)
                    || !Files.isRegularFile(metaFile, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            PersistedSessionMetadata persisted = jsonMapper.readValue(
                    Files.readString(metaFile, StandardCharsets.UTF_8), PersistedSessionMetadata.class);
            if (persisted == null || persisted.files() == null) {
                return null;
            }
            if (persisted.ownerUserId() != null && !persisted.ownerUserId().isBlank()
                    && !userId.equals(persisted.ownerUserId().trim())) {
                return null;
            }
            return new SessionMetadata(persisted.files());
        } catch (Exception ex) {
            log.debug("Load workspace meta from disk skipped (user={}, session={}): {}", userId, sessionId, ex.getMessage());
            return null;
        }
    }

    private void persistSessionMetaToDisk(String userId, String sessionId, SessionMetadata metadata) {
        try {
            AgentScopeProperties.Workspace cfg = workspaceConfig();
            Path baseRoot = ensureSafeBaseDir(cfg);
            Path sessionDir = resolveSafeSessionDir(baseRoot, userId, sessionId, false);
            if (!Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            Path metaFile = sessionDir.resolve(DISK_META_FILENAME).normalize();
            Path tmpFile = sessionDir.resolve(DISK_META_TMP_FILENAME).normalize();
            if (!metaFile.startsWith(sessionDir) || !tmpFile.startsWith(sessionDir)) {
                return;
            }
            if (Files.isSymbolicLink(metaFile) || Files.isSymbolicLink(tmpFile)) {
                return;
            }
            PersistedSessionMetadata persisted = new PersistedSessionMetadata(
                    userId,
                    sessionId,
                    clock.instant().toString(),
                    metadata == null || metadata.files() == null ? Map.of() : metadata.files()
            );
            String raw = jsonMapper.writeValueAsString(persisted);
            Files.writeString(tmpFile, raw, StandardCharsets.UTF_8);
            try {
                Files.move(tmpFile, metaFile,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(tmpFile, metaFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            touchSessionTimestamps(sessionDir, metaFile);
        } catch (Exception ex) {
            log.debug("Persist workspace meta to disk skipped (user={}, session={}): {}", userId, sessionId, ex.getMessage());
        }
    }

    private static void deleteDiskMetaFiles(Path sessionDir) {
        if (sessionDir == null) {
            return;
        }
        try {
            Files.deleteIfExists(sessionDir.resolve(DISK_META_FILENAME).normalize());
            Files.deleteIfExists(sessionDir.resolve(DISK_META_TMP_FILENAME).normalize());
        } catch (IOException ignored) {
            // 忽略清理遗留临时元数据错误
        }
    }

    private void deleteSessionMeta(String userId, String sessionId) {
        String memKey = userId + ":" + sessionId;
        memoryMeta.remove(memKey);
        if (redis == null) {
            return;
        }
        try {
            redis.delete(metaKey(userId, sessionId));
        } catch (RuntimeException ex) {
            log.debug("Redis workspace meta delete fallback to memory only: {}", ex.getMessage());
        }
    }

    private Path ensureSafeBaseDir(AgentScopeProperties.Workspace cfg) throws IOException {
        Path base = Path.of(cfg.getBaseDir()).toAbsolutePath().normalize();
        if (Files.exists(base, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(base)) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "沙箱工作区根目录安全校验失败。", true);
        }
        if (!Files.exists(base, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(base);
        }
        return base;
    }

    private Path resolveSafeSessionDir(Path baseRoot, String normUser, String normSession, boolean createIfMissing)
            throws IOException {
        Path userDir = baseRoot.resolve(normUser).normalize();
        if (!userDir.startsWith(baseRoot) || !baseRoot.equals(userDir.getParent())) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "非法的用户工作区路径。", true);
        }
        if (Files.exists(userDir, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(userDir)) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "拒绝访问符号链接工作区目录。", true);
        }

        Path sessionDir = userDir.resolve(normSession).normalize();
        if (!sessionDir.startsWith(userDir) || !userDir.equals(sessionDir.getParent())) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "非法的会话工作区路径。", true);
        }
        if (Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(sessionDir)) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "拒绝访问符号链接会话目录。", true);
        }

        if (createIfMissing && !Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(sessionDir);
        }
        if (Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
            Path realBase = baseRoot.toRealPath();
            Path realSession = sessionDir.toRealPath(LinkOption.NOFOLLOW_LINKS);
            if (!realSession.startsWith(realBase)) {
                throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "沙箱目录越界安全校验失败。", true);
            }
        }
        return sessionDir;
    }

    private Path resolveSafeTargetFile(Path sessionDir, String validFilename) throws IOException {
        Path target = sessionDir.resolve(validFilename).normalize();
        if (!target.startsWith(sessionDir) || !sessionDir.equals(target.getParent())) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "检测到非法路径穿越企图。", true);
        }
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(target) || Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "拒绝读写符号链接或非普通文件。", true);
            }
            Path realSession = sessionDir.toRealPath(LinkOption.NOFOLLOW_LINKS);
            Path realTarget = target.toRealPath(LinkOption.NOFOLLOW_LINKS);
            if (!realTarget.startsWith(realSession) || !realSession.equals(realTarget.getParent())) {
                throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "文件真实路径逃逸校验失败。", true);
            }
        }
        return target;
    }

    private List<Path> listSafeFiles(Path sessionDir) throws IOException {
        if (!Files.exists(sessionDir, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        List<Path> valid = new ArrayList<>();
        try (Stream<Path> stream = Files.list(sessionDir)) {
            for (Path p : stream.toList()) {
                if (Files.isSymbolicLink(p) || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                String name = p.getFileName().toString();
                if (SAFE_FILENAME_PATTERN.matcher(name).matches()) {
                    valid.add(p);
                }
            }
        }
        return valid;
    }

    private static long sumFilesSize(List<Path> files) throws IOException {
        long sum = 0L;
        for (Path f : files) {
            sum += Files.size(f);
        }
        return sum;
    }

    private static long measureGlobalSandboxBytes(Path baseRoot) throws IOException {
        if (!Files.exists(baseRoot, LinkOption.NOFOLLOW_LINKS)) {
            return 0L;
        }
        long total = 0L;
        try (Stream<Path> walk = Files.walk(baseRoot, 4)) {
            for (Path p : walk.toList()) {
                if (!Files.isSymbolicLink(p) && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    total += Files.size(p);
                }
            }
        }
        return total;
    }

    private record SessionDiskEntry(Path dir, long bytes, Instant lastModified) {
    }

    private static List<SessionDiskEntry> listAllSessionDirsByMtime(Path baseRoot, Path excludedSession) throws IOException {
        List<SessionDiskEntry> entries = new ArrayList<>();
        try (Stream<Path> users = Files.list(baseRoot)) {
            for (Path userDir : users.toList()) {
                if (!Files.isDirectory(userDir, LinkOption.NOFOLLOW_LINKS)
                        || Files.isSymbolicLink(userDir)
                        || ".ctx_offload".equals(userDir.getFileName().toString())) {
                    continue;
                }
                try (Stream<Path> sessions = Files.list(userDir)) {
                    for (Path sessDir : sessions.toList()) {
                        if (!Files.isDirectory(sessDir, LinkOption.NOFOLLOW_LINKS)
                                || Files.isSymbolicLink(sessDir)
                                || sessDir.equals(excludedSession)) {
                            continue;
                        }
                        long bytes = measureSessionDirBytes(sessDir);
                        Instant mtime = resolveSessionLastModified(sessDir);
                        entries.add(new SessionDiskEntry(sessDir, bytes, mtime));
                    }
                }
            }
        }
        entries.sort(Comparator.comparing(SessionDiskEntry::lastModified));
        return entries;
    }

    private static long measureSessionDirBytes(Path sessDir) throws IOException {
        long bytes = 0L;
        try (Stream<Path> stream = Files.list(sessDir)) {
            for (Path p : stream.toList()) {
                if (!Files.isSymbolicLink(p) && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    bytes += Files.size(p);
                }
            }
        }
        return bytes;
    }

    private static Instant resolveSessionLastModified(Path sessionDir) throws IOException {
        Instant latest = Files.getLastModifiedTime(sessionDir, LinkOption.NOFOLLOW_LINKS).toInstant();
        try (Stream<Path> stream = Files.list(sessionDir)) {
            for (Path p : stream.toList()) {
                if (!Files.isSymbolicLink(p) && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    Instant t = Files.getLastModifiedTime(p, LinkOption.NOFOLLOW_LINKS).toInstant();
                    if (t.isAfter(latest)) {
                        latest = t;
                    }
                }
            }
        }
        return latest;
    }

    private void touchSessionTimestamps(Path sessionDir, Path targetFile) {
        try {
            FileTime nowTime = FileTime.from(clock.instant());
            if (targetFile != null && Files.exists(targetFile, LinkOption.NOFOLLOW_LINKS)) {
                Files.setLastModifiedTime(targetFile, nowTime);
            }
            Files.setLastModifiedTime(sessionDir, nowTime);
        } catch (IOException ignored) {
            // 忽略文件系统时间戳精度限制
        }
    }

    private static void deleteDirectoryRecursively(Path dir) throws IOException {
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(dir)) {
            return;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path p : stream.toList()) {
                if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(p)) {
                    deleteDirectoryRecursively(p);
                } else {
                    Files.deleteIfExists(p);
                }
            }
        }
        Files.deleteIfExists(dir);
    }

    private static void deleteDirectoryIfEmpty(Path dir) {
        if (dir == null || !Files.exists(dir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(dir)) {
            return;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            if (stream.findAny().isEmpty()) {
                Files.deleteIfExists(dir);
            }
        } catch (IOException ignored) {
            // 忽略并发创建导致的非空情况
        }
    }

    public static String normalizeUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHORIZED, "请先登录后再访问学习工作区。", true);
        }
        String trimmed = userId.trim();
        if ("anonymous".equalsIgnoreCase(trimmed) || "__anon__".equalsIgnoreCase(trimmed)) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHORIZED, "请先登录后再访问学习工作区。", true);
        }
        if (!SAFE_ID_PATTERN.matcher(trimmed).matches()) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "非法的用户身份标识。", true);
        }
        return trimmed;
    }

    public static String normalizeSessionId(String rawSessionId) {
        if (rawSessionId == null || rawSessionId.isBlank()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "缺少有效的会话 ID。", true);
        }
        String trimmed = rawSessionId.trim();
        if (trimmed.startsWith("tutor:") && trimmed.length() > "tutor:".length()) {
            trimmed = trimmed.substring("tutor:".length()).trim();
        }
        if (!SAFE_ID_PATTERN.matcher(trimmed).matches()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "会话 ID 格式无效。", true);
        }
        return trimmed;
    }

    public static boolean isSafeWorkspaceFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return false;
        }
        String trimmed = filename.trim();
        if (trimmed.indexOf('\0') >= 0 || trimmed.contains("/") || trimmed.contains("\\")
                || trimmed.contains("..") || trimmed.startsWith(".")) {
            return false;
        }
        if (!SAFE_FILENAME_PATTERN.matcher(trimmed).matches()) {
            return false;
        }
        String ext = extractExtension(trimmed).toLowerCase(Locale.ROOT);
        return ALLOWED_EXTENSIONS.contains(ext);
    }

    public static String validateFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_WORKSPACE_FILENAME", "文件名不能为空。", true);
        }
        String trimmed = filename.trim();
        if (trimmed.indexOf('\0') >= 0 || trimmed.contains("/") || trimmed.contains("\\")
                || trimmed.contains("..") || trimmed.startsWith(".")) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_WORKSPACE_FILENAME",
                    "文件名禁止包含路径分隔符、隐藏前缀或穿越片段。", true);
        }
        if (!SAFE_FILENAME_PATTERN.matcher(trimmed).matches()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_WORKSPACE_FILENAME",
                    "文件名仅允许中英文、数字、点、下划线和短横线，且仅支持 .md / .mmd / .csv / .txt。", true);
        }
        String ext = extractExtension(trimmed).toLowerCase(Locale.ROOT);
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_WORKSPACE_FILENAME",
                    "工作区仅支持创建 .md / .mmd / .csv / .txt 文件。", true);
        }
        return trimmed;
    }

    public static String sanitizeAndVerifyContent(String content) {
        if (content == null || content.isBlank()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "学习产物内容不能为空。", true);
        }
        if (FORBIDDEN_LEAK_CONTENT_PATTERN.matcher(content).find()) {
            throw new AiFailure(HttpStatus.FORBIDDEN, "FORBIDDEN_WORKSPACE_CONTENT",
                    "工作区严禁写入系统约束模板正文或测验标准答案字段。", true);
        }
        String scrubbed = EvidenceAndAntiCheatMiddleware.scrubModelOutput(content);
        return EvidenceAndAntiCheatMiddleware.scrubToolAnswers(scrubbed);
    }

    private static String sanitizeSummary(String summary, String fallback) {
        if (summary == null || summary.isBlank()) {
            return fallback;
        }
        String cleaned = EvidenceAndAntiCheatMiddleware.scrubModelOutput(summary).replaceAll("\\s+", " ").trim();
        if (cleaned.isEmpty()) {
            return fallback;
        }
        return cleaned.length() <= 140 ? cleaned : cleaned.substring(0, 140);
    }

    private static int countExactMatches(String text, String target) {
        int count = 0;
        int from = 0;
        while ((from = text.indexOf(target, from)) >= 0) {
            count++;
            from += target.length();
        }
        return count;
    }

    private static String extractExtension(String filename) {
        int idx = filename.lastIndexOf('.');
        return idx < 0 ? "" : filename.substring(idx).toLowerCase(Locale.ROOT);
    }

    private void requireEnabled() {
        if (!workspaceConfig().isEnabled()) {
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "WORKSPACE_DISABLED", "会话沙箱工作区功能当前未启用。", true);
        }
    }

    private AgentScopeProperties.Workspace workspaceConfig() {
        return properties.getWorkspace() == null ? new AgentScopeProperties.Workspace() : properties.getWorkspace();
    }

    private String keyPrefix() {
        String p = properties.getSession() == null ? "slp:as:" : properties.getSession().getKeyPrefix();
        String base = (p != null && p.startsWith("slp:")) ? p : "slp:as:";
        return base + "ws:";
    }

    private String ownerKey(String sessionId) {
        return keyPrefix() + "owner:" + sessionId;
    }

    private String metaKey(String userId, String sessionId) {
        return keyPrefix() + "meta:" + userId + ":" + sessionId;
    }

    private ReentrantLock stripeLock(String sessionId) {
        int idx = Math.floorMod(sessionId.hashCode(), LOCK_STRIPES);
        return lockStripes[idx];
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record SessionMetadata(Map<String, FileMetadata> files) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record FileMetadata(int revision, List<WorkspaceFileRevision> revisions) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PersistedSessionMetadata(
            String ownerUserId,
            String sessionId,
            String updatedAt,
            Map<String, FileMetadata> files
    ) {
    }
}
