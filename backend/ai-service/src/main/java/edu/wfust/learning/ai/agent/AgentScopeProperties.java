package edu.wfust.learning.ai.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * AgentScope Java 2.0.5 运行时配置属性。
 */
@ConfigurationProperties(prefix = "agentscope")
public class AgentScopeProperties {
    private boolean enabled = true;
    private boolean fallbackToToollessOnUnsupportedTools = true;
    private int maxIters = 6;
    private int toolOutputMaxChars = 2400;
    private Session session = new Session();
    private Compaction compaction = new Compaction();
    private Hitl hitl = new Hitl();
    private Studio studio = new Studio();
    private Observability observability = new Observability();
    private Workspace workspace = new Workspace();
    private Fanout fanout = new Fanout();
    private PptPipeline pptPipeline = new PptPipeline();
    private IntentRouter intentRouter = new IntentRouter();
    private Planner planner = new Planner();
    private Runtime runtime = new Runtime();
    private Faithfulness faithfulness = new Faithfulness();
    private Scaffolding scaffolding = new Scaffolding();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isFallbackToToollessOnUnsupportedTools() {
        return fallbackToToollessOnUnsupportedTools;
    }

    public void setFallbackToToollessOnUnsupportedTools(boolean fallbackToToollessOnUnsupportedTools) {
        this.fallbackToToollessOnUnsupportedTools = fallbackToToollessOnUnsupportedTools;
    }

    public int getMaxIters() {
        return maxIters;
    }

    public void setMaxIters(int maxIters) {
        this.maxIters = maxIters > 0 ? maxIters : 6;
    }

    public int getToolOutputMaxChars() {
        return toolOutputMaxChars;
    }

    public void setToolOutputMaxChars(int toolOutputMaxChars) {
        this.toolOutputMaxChars = toolOutputMaxChars >= 200 ? toolOutputMaxChars : 2400;
    }

    public Session getSession() {
        return session;
    }

    public void setSession(Session session) {
        this.session = session == null ? new Session() : session;
    }

    public Compaction getCompaction() {
        return compaction;
    }

    public void setCompaction(Compaction compaction) {
        this.compaction = compaction == null ? new Compaction() : compaction;
    }

    public Hitl getHitl() {
        return hitl;
    }

    public void setHitl(Hitl hitl) {
        this.hitl = hitl == null ? new Hitl() : hitl;
    }

    public Studio getStudio() {
        return studio;
    }

    public void setStudio(Studio studio) {
        this.studio = studio == null ? new Studio() : studio;
    }

    public Observability getObservability() {
        return observability;
    }

    public void setObservability(Observability observability) {
        this.observability = observability == null ? new Observability() : observability;
    }

    public Workspace getWorkspace() {
        return workspace;
    }

    public void setWorkspace(Workspace workspace) {
        this.workspace = workspace == null ? new Workspace() : workspace;
    }

    public Fanout getFanout() {
        return fanout;
    }

    public void setFanout(Fanout fanout) {
        this.fanout = fanout == null ? new Fanout() : fanout;
    }

    public PptPipeline getPptPipeline() {
        return pptPipeline;
    }

    public void setPptPipeline(PptPipeline pptPipeline) {
        this.pptPipeline = pptPipeline == null ? new PptPipeline() : pptPipeline;
    }

    public IntentRouter getIntentRouter() {
        return intentRouter;
    }

    public void setIntentRouter(IntentRouter intentRouter) {
        this.intentRouter = intentRouter == null ? new IntentRouter() : intentRouter;
    }

    public Planner getPlanner() {
        return planner;
    }

    public void setPlanner(Planner planner) {
        this.planner = planner == null ? new Planner() : planner;
    }

    public Runtime getRuntime() {
        return runtime;
    }

    public void setRuntime(Runtime runtime) {
        this.runtime = runtime == null ? new Runtime() : runtime;
    }

    public Faithfulness getFaithfulness() {
        return faithfulness;
    }

    public void setFaithfulness(Faithfulness faithfulness) {
        this.faithfulness = faithfulness == null ? new Faithfulness() : faithfulness;
    }

    public Scaffolding getScaffolding() {
        return scaffolding;
    }

    public void setScaffolding(Scaffolding scaffolding) {
        this.scaffolding = scaffolding == null ? new Scaffolding() : scaffolding;
    }

    /** 分布式会话持久化配置（适配生产 Redis ACL ~slp:* 约束）。 */
    public static class Session {
        private static final Duration MIN_TTL = Duration.ofMinutes(1);
        private static final Duration MAX_TTL = Duration.ofDays(7);

        private String store = "redis";
        private Duration ttl = Duration.ofHours(24);
        private int maxEntryBytes = 131072;
        private String keyPrefix = "slp:as:";
        private int maxMemorySessions = 512;

        public String getStore() {
            return store;
        }

        public void setStore(String store) {
            if (store == null || store.isBlank()) {
                this.store = "redis";
                return;
            }
            String normalized = store.trim().toLowerCase();
            this.store = "memory".equals(normalized) ? "memory" : "redis";
        }

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            if (ttl == null || ttl.compareTo(MIN_TTL) < 0) {
                this.ttl = Duration.ofDays(7);
            } else if (ttl.compareTo(MAX_TTL) > 0) {
                this.ttl = MAX_TTL;
            } else {
                this.ttl = ttl;
            }
        }

        public int getMaxEntryBytes() {
            return maxEntryBytes;
        }

        public void setMaxEntryBytes(int maxEntryBytes) {
            this.maxEntryBytes = Math.max(4096, maxEntryBytes);
        }

        public String getKeyPrefix() {
            return keyPrefix;
        }

        public void setKeyPrefix(String keyPrefix) {
            if (keyPrefix == null || keyPrefix.isBlank() || !keyPrefix.startsWith("slp:")) {
                this.keyPrefix = "slp:as:";
                return;
            }
            this.keyPrefix = keyPrefix.endsWith(":") ? keyPrefix : keyPrefix + ":";
        }

        public int getMaxMemorySessions() {
            return maxMemorySessions;
        }

        public void setMaxMemorySessions(int maxMemorySessions) {
            this.maxMemorySessions = Math.max(16, maxMemorySessions);
        }
    }

    /** 多轮上下文自动压缩配置（高低水位迟滞 + 结构化锚点 + 可选异步增量 LLM 语义摘要）。 */
    public static class Compaction {
        private boolean enabled = true;
        private int maxMessages = 12;
        private int maxChars = 12000;
        private int keepRecentMessages = 6;
        private int maxSummaryChars = 1800;
        private double lowWatermarkRatio = 0.55;
        private boolean asyncLlmSummaryEnabled = false;
        private int llmSummaryMaxTokens = 320;
        private long llmSummaryTimeoutMs = 8000L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getMaxMessages() {
            return maxMessages;
        }

        public void setMaxMessages(int maxMessages) {
            this.maxMessages = Math.max(4, maxMessages);
        }

        public int getMaxChars() {
            return maxChars;
        }

        public void setMaxChars(int maxChars) {
            this.maxChars = Math.max(2000, maxChars);
        }

        public int getKeepRecentMessages() {
            return keepRecentMessages;
        }

        public void setKeepRecentMessages(int keepRecentMessages) {
            this.keepRecentMessages = Math.max(2, keepRecentMessages);
        }

        public int getMaxSummaryChars() {
            return maxSummaryChars;
        }

        public void setMaxSummaryChars(int maxSummaryChars) {
            this.maxSummaryChars = Math.max(400, maxSummaryChars);
        }

        public double getLowWatermarkRatio() {
            return lowWatermarkRatio;
        }

        public void setLowWatermarkRatio(double lowWatermarkRatio) {
            if (!Double.isFinite(lowWatermarkRatio)) {
                this.lowWatermarkRatio = 0.55;
                return;
            }
            this.lowWatermarkRatio = Math.max(0.2, Math.min(0.9, lowWatermarkRatio));
        }

        public boolean isAsyncLlmSummaryEnabled() {
            return asyncLlmSummaryEnabled;
        }

        public void setAsyncLlmSummaryEnabled(boolean asyncLlmSummaryEnabled) {
            this.asyncLlmSummaryEnabled = asyncLlmSummaryEnabled;
        }

        public int getLlmSummaryMaxTokens() {
            return llmSummaryMaxTokens;
        }

        public void setLlmSummaryMaxTokens(int llmSummaryMaxTokens) {
            this.llmSummaryMaxTokens = Math.max(128, Math.min(768, llmSummaryMaxTokens));
        }

        public long getLlmSummaryTimeoutMs() {
            return llmSummaryTimeoutMs;
        }

        public void setLlmSummaryTimeoutMs(long llmSummaryTimeoutMs) {
            this.llmSummaryTimeoutMs = Math.max(1000L, Math.min(30000L, llmSummaryTimeoutMs));
        }
    }

    /** 三态权限引擎与 HITL 审批闭环配置。 */
    public static class Hitl {
        private static final Duration MIN_PROPOSAL_TTL = Duration.ofMinutes(1);
        private static final Duration MAX_PROPOSAL_TTL = Duration.ofMinutes(60);
        private static final Duration MIN_LOCK_TTL = Duration.ofSeconds(3);
        private static final Duration MAX_LOCK_TTL = Duration.ofSeconds(60);

        private Duration proposalTtl = Duration.ofMinutes(15);
        private Duration lockTtl = Duration.ofSeconds(15);
        private int maxProposalsPerTurn = 3;
        private int maxMemoryProposals = 512;

        public Duration getProposalTtl() {
            return proposalTtl;
        }

        public void setProposalTtl(Duration proposalTtl) {
            if (proposalTtl == null || proposalTtl.compareTo(MIN_PROPOSAL_TTL) < 0) {
                this.proposalTtl = Duration.ofMinutes(15);
            } else if (proposalTtl.compareTo(MAX_PROPOSAL_TTL) > 0) {
                this.proposalTtl = MAX_PROPOSAL_TTL;
            } else {
                this.proposalTtl = proposalTtl;
            }
        }

        public Duration getLockTtl() {
            return lockTtl;
        }

        public void setLockTtl(Duration lockTtl) {
            if (lockTtl == null || lockTtl.compareTo(MIN_LOCK_TTL) < 0) {
                this.lockTtl = Duration.ofSeconds(15);
            } else if (lockTtl.compareTo(MAX_LOCK_TTL) > 0) {
                this.lockTtl = MAX_LOCK_TTL;
            } else {
                this.lockTtl = lockTtl;
            }
        }

        public int getMaxProposalsPerTurn() {
            return maxProposalsPerTurn;
        }

        public void setMaxProposalsPerTurn(int maxProposalsPerTurn) {
            if (maxProposalsPerTurn < 1) {
                this.maxProposalsPerTurn = 1;
            } else {
                this.maxProposalsPerTurn = Math.min(5, maxProposalsPerTurn);
            }
        }

        public int getMaxMemoryProposals() {
            return maxMemoryProposals;
        }

        public void setMaxMemoryProposals(int maxMemoryProposals) {
            this.maxMemoryProposals = Math.max(32, maxMemoryProposals);
        }
    }

    /** AgentScope Studio 可选异步脱敏上报配置（默认关闭，绝不阻塞主链路）。 */
    public static class Studio {
        private boolean enabled = false;
        private String url = "http://127.0.0.1:3000";
        private String tracingUrl = "";
        private String project = "software-learning-platform";
        private String runName = "slp-ai-service";
        private int timeoutMs = 2500;
        private int queueCapacity = 128;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url == null ? "" : url.trim();
        }

        public String getTracingUrl() {
            return tracingUrl;
        }

        public void setTracingUrl(String tracingUrl) {
            this.tracingUrl = tracingUrl == null ? "" : tracingUrl.trim();
        }

        public boolean hasValidStudioUrl() {
            return isHttpUrl(url);
        }

        /**
         * 规避 StudioManager 仅取 path 丢失协议与主机的缺陷：始终返回完整 http(s)://host[:port]/v1/traces。
         */
        public String resolvedTracingUrl() {
            if (isHttpUrl(tracingUrl)) {
                return tracingUrl.trim();
            }
            String base = hasValidStudioUrl() ? url.trim() : "http://127.0.0.1:3000";
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            return base + "/v1/traces";
        }

        private static boolean isHttpUrl(String candidate) {
            if (candidate == null || candidate.isBlank()) {
                return false;
            }
            String lower = candidate.trim().toLowerCase();
            return lower.startsWith("http://") || lower.startsWith("https://");
        }

        public String getProject() {
            return project;
        }

        public void setProject(String project) {
            this.project = (project == null || project.isBlank()) ? "software-learning-platform" : project.trim();
        }

        public String getRunName() {
            return runName;
        }

        public void setRunName(String runName) {
            this.runName = (runName == null || runName.isBlank()) ? "slp-ai-service" : runName.trim();
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = Math.max(500, Math.min(15000, timeoutMs));
        }

        public int getQueueCapacity() {
            return queueCapacity;
        }

        public void setQueueCapacity(int queueCapacity) {
            this.queueCapacity = Math.max(16, Math.min(1024, queueCapacity));
        }
    }

    /** 原生管理端「智能体观测台」聚合与窗口保留配置。 */
    public static class Observability {
        private int maxRecentTraces = 100;
        private int retentionSeconds = 86400;
        // POJO 默认 0ms 同步刷盘以便单测确定性校验；application.yml 默认 1500ms 合并突发写
        private long persistDebounceMs = 0L;

        public int getMaxRecentTraces() {
            return maxRecentTraces;
        }

        public void setMaxRecentTraces(int maxRecentTraces) {
            this.maxRecentTraces = Math.max(20, Math.min(500, maxRecentTraces));
        }

        public int getRetentionSeconds() {
            return retentionSeconds;
        }

        public void setRetentionSeconds(int retentionSeconds) {
            this.retentionSeconds = Math.max(300, Math.min(604800, retentionSeconds));
        }

        public long getPersistDebounceMs() {
            return persistDebounceMs;
        }

        public void setPersistDebounceMs(long persistDebounceMs) {
            this.persistDebounceMs = Math.max(0L, Math.min(30_000L, persistDebounceMs));
        }

        public Duration retentionDuration() {
            return Duration.ofSeconds(retentionSeconds);
        }
    }

    /** 学习助手会话级隔离沙箱工作区文件工具配置。 */
    public static class Workspace {
        private static final Duration MIN_TTL = Duration.ofMinutes(5);
        private static final Duration MAX_TTL = Duration.ofDays(365);

        private boolean enabled = true;
        private String baseDir = "./data/agent-workspace";
        private int maxFilesPerSession = 10;
        private int maxFileBytes = 262144;
        private int maxSessionBytes = 1048576;
        private long maxTotalBytes = 134217728L;
        private Duration ttl = Duration.ofDays(7);
        private boolean expireByTtl = false;
        private String writePermission = "allow";
        private int maxRevisionsPerFile = 5;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBaseDir() {
            return baseDir;
        }

        public void setBaseDir(String baseDir) {
            if (baseDir == null || baseDir.isBlank()) {
                this.baseDir = "./data/agent-workspace";
            } else {
                this.baseDir = baseDir.trim();
            }
        }

        public int getMaxFilesPerSession() {
            return maxFilesPerSession;
        }

        public void setMaxFilesPerSession(int maxFilesPerSession) {
            this.maxFilesPerSession = Math.max(1, Math.min(50, maxFilesPerSession));
        }

        public int getMaxFileBytes() {
            return maxFileBytes;
        }

        public void setMaxFileBytes(int maxFileBytes) {
            this.maxFileBytes = Math.max(4096, Math.min(1048576, maxFileBytes));
        }

        public int getMaxSessionBytes() {
            return maxSessionBytes;
        }

        public void setMaxSessionBytes(int maxSessionBytes) {
            this.maxSessionBytes = Math.max(16384, Math.min(10485760, maxSessionBytes));
        }

        public long getMaxTotalBytes() {
            return maxTotalBytes;
        }

        public void setMaxTotalBytes(long maxTotalBytes) {
            this.maxTotalBytes = Math.max(65536L, Math.min(2147483648L, maxTotalBytes));
        }

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            if (ttl == null || ttl.compareTo(MIN_TTL) < 0) {
                this.ttl = Duration.ofDays(7);
            } else if (ttl.compareTo(MAX_TTL) > 0) {
                this.ttl = MAX_TTL;
            } else {
                this.ttl = ttl;
            }
        }

        public boolean isExpireByTtl() {
            return expireByTtl;
        }

        public void setExpireByTtl(boolean expireByTtl) {
            this.expireByTtl = expireByTtl;
        }

        public String getWritePermission() {
            return writePermission;
        }

        public void setWritePermission(String writePermission) {
            if (writePermission != null && "ask".equalsIgnoreCase(writePermission.trim())) {
                this.writePermission = "ask";
            } else {
                this.writePermission = "allow";
            }
        }

        public boolean isAskBeforeWrite() {
            return "ask".equalsIgnoreCase(writePermission);
        }

        public int getMaxRevisionsPerFile() {
            return maxRevisionsPerFile;
        }

        public void setMaxRevisionsPerFile(int maxRevisionsPerFile) {
            this.maxRevisionsPerFile = Math.max(1, Math.min(20, maxRevisionsPerFile));
        }
    }

    /** 复杂学习请求并行子智能体 Fanout 编排配置。 */
    public static class Fanout {
        private static final Duration MIN_TIMEOUT = Duration.ofSeconds(2);
        private static final Duration MAX_TIMEOUT = Duration.ofSeconds(60);

        private boolean enabled = true;
        private Duration branchTimeout = Duration.ofSeconds(15);
        private boolean parallelToolExecution = true;
        private int maxParallelThreads = 4;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public Duration getBranchTimeout() {
            return branchTimeout;
        }

        public void setBranchTimeout(Duration branchTimeout) {
            if (branchTimeout == null || branchTimeout.compareTo(MIN_TIMEOUT) < 0) {
                this.branchTimeout = Duration.ofSeconds(15);
            } else if (branchTimeout.compareTo(MAX_TIMEOUT) > 0) {
                this.branchTimeout = MAX_TIMEOUT;
            } else {
                this.branchTimeout = branchTimeout;
            }
        }

        public boolean isParallelToolExecution() {
            return parallelToolExecution;
        }

        public void setParallelToolExecution(boolean parallelToolExecution) {
            this.parallelToolExecution = parallelToolExecution;
        }

        public int getMaxParallelThreads() {
            return maxParallelThreads;
        }

        public void setMaxParallelThreads(int maxParallelThreads) {
            this.maxParallelThreads = Math.max(2, Math.min(16, maxParallelThreads));
        }
    }

    /** 管理端 PPT 智能建课流水线配置。 */
    public static class PptPipeline {
        private static final Duration MIN_JOB_TTL = Duration.ofMinutes(10);
        private static final Duration MAX_JOB_TTL = Duration.ofDays(7);
        private static final Duration MIN_LOCK_TTL = Duration.ofSeconds(5);
        private static final Duration MAX_LOCK_TTL = Duration.ofMinutes(5);

        private boolean enabled = true;
        private Duration jobTtl = Duration.ofHours(24);
        private Duration lockTtl = Duration.ofSeconds(30);
        private int maxMemoryJobs = 64;
        private int maxEntryBytes = 524288;
        private long maxFileBytes = 15L * 1024L * 1024L;
        private int maxSlides = 120;
        private int chunkSizeSlides = 6;
        private int chunkOverlapSlides = 1;
        private Duration stageTimeout = Duration.ofSeconds(90);
        private Duration commitReadTimeout = Duration.ofSeconds(45);
        private boolean crossGraphAuditEnabled = true;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public Duration getJobTtl() { return jobTtl; }
        public void setJobTtl(Duration jobTtl) {
            if (jobTtl == null || jobTtl.compareTo(MIN_JOB_TTL) < 0) {
                this.jobTtl = Duration.ofHours(24);
            } else if (jobTtl.compareTo(MAX_JOB_TTL) > 0) {
                this.jobTtl = MAX_JOB_TTL;
            } else {
                this.jobTtl = jobTtl;
            }
        }
        public Duration getLockTtl() { return lockTtl; }
        public void setLockTtl(Duration lockTtl) {
            if (lockTtl == null || lockTtl.compareTo(MIN_LOCK_TTL) < 0) {
                this.lockTtl = Duration.ofSeconds(30);
            } else if (lockTtl.compareTo(MAX_LOCK_TTL) > 0) {
                this.lockTtl = MAX_LOCK_TTL;
            } else {
                this.lockTtl = lockTtl;
            }
        }
        public int getMaxMemoryJobs() { return maxMemoryJobs; }
        public void setMaxMemoryJobs(int maxMemoryJobs) { this.maxMemoryJobs = Math.max(8, Math.min(256, maxMemoryJobs)); }
        public int getMaxEntryBytes() { return maxEntryBytes; }
        public void setMaxEntryBytes(int maxEntryBytes) { this.maxEntryBytes = Math.max(32768, Math.min(2097152, maxEntryBytes)); }
        public long getMaxFileBytes() { return maxFileBytes; }
        public void setMaxFileBytes(long maxFileBytes) { this.maxFileBytes = Math.max(1024L * 1024L, Math.min(30L * 1024L * 1024L, maxFileBytes)); }
        public int getMaxSlides() { return maxSlides; }
        public void setMaxSlides(int maxSlides) { this.maxSlides = Math.max(10, Math.min(200, maxSlides)); }
        public int getChunkSizeSlides() { return chunkSizeSlides; }
        public void setChunkSizeSlides(int chunkSizeSlides) { this.chunkSizeSlides = Math.max(2, Math.min(12, chunkSizeSlides)); }
        public int getChunkOverlapSlides() { return chunkOverlapSlides; }
        public void setChunkOverlapSlides(int chunkOverlapSlides) { this.chunkOverlapSlides = Math.max(0, Math.min(3, chunkOverlapSlides)); }
        public Duration getStageTimeout() { return stageTimeout; }
        public void setStageTimeout(Duration stageTimeout) {
            if (stageTimeout == null || stageTimeout.compareTo(Duration.ofSeconds(10)) < 0) {
                this.stageTimeout = Duration.ofSeconds(90);
            } else {
                this.stageTimeout = stageTimeout;
            }
        }
        public Duration getCommitReadTimeout() { return commitReadTimeout; }
        public void setCommitReadTimeout(Duration commitReadTimeout) {
            if (commitReadTimeout == null || commitReadTimeout.compareTo(Duration.ofSeconds(5)) < 0) {
                this.commitReadTimeout = Duration.ofSeconds(45);
            } else {
                this.commitReadTimeout = commitReadTimeout;
            }
        }
        public boolean isCrossGraphAuditEnabled() { return crossGraphAuditEnabled; }
        public void setCrossGraphAuditEnabled(boolean crossGraphAuditEnabled) {
            this.crossGraphAuditEnabled = crossGraphAuditEnabled;
        }
    }

    /** 混合意图识别与动态工具裁剪配置（兼容 DeepSeek 等思考模型的 Token 余量）。 */
    public static class IntentRouter {
        private static final Duration MIN_L2_TIMEOUT = Duration.ofSeconds(1);
        private static final Duration MAX_L2_TIMEOUT = Duration.ofSeconds(15);

        private boolean enabled = true;
        private boolean llmFallbackEnabled = true;
        private double l1ConfidenceThreshold = 0.75;
        private Duration l2Timeout = Duration.ofSeconds(4);
        private int l2MaxTokens = 512;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public boolean isLlmFallbackEnabled() { return llmFallbackEnabled; }
        public void setLlmFallbackEnabled(boolean llmFallbackEnabled) { this.llmFallbackEnabled = llmFallbackEnabled; }
        public double getL1ConfidenceThreshold() { return l1ConfidenceThreshold; }
        public void setL1ConfidenceThreshold(double l1ConfidenceThreshold) {
            if (Double.isNaN(l1ConfidenceThreshold) || Double.isInfinite(l1ConfidenceThreshold)) {
                this.l1ConfidenceThreshold = 0.75;
                return;
            }
            this.l1ConfidenceThreshold = Math.max(0.40, Math.min(0.99, l1ConfidenceThreshold));
        }
        public Duration getL2Timeout() { return l2Timeout; }
        public void setL2Timeout(Duration l2Timeout) {
            if (l2Timeout == null || l2Timeout.compareTo(MIN_L2_TIMEOUT) < 0) {
                this.l2Timeout = Duration.ofSeconds(4);
            } else if (l2Timeout.compareTo(MAX_L2_TIMEOUT) > 0) {
                this.l2Timeout = MAX_L2_TIMEOUT;
            } else {
                this.l2Timeout = l2Timeout;
            }
        }
        public int getL2MaxTokens() { return l2MaxTokens; }
        public void setL2MaxTokens(int l2MaxTokens) {
            this.l2MaxTokens = Math.max(128, Math.min(2048, l2MaxTokens));
        }
    }

    /** Plan-and-Execute 多步学习规划器配置（支持思考模型合理配额与快速回退）。 */
    public static class Planner {
        private static final Duration MIN_PLANNER_TIMEOUT = Duration.ofSeconds(1);
        private static final Duration MAX_PLANNER_TIMEOUT = Duration.ofSeconds(20);

        private boolean enabled = true;
        private boolean llmPlannerEnabled = true;
        private int maxSteps = 4;
        private Duration plannerTimeout = Duration.ofSeconds(5);
        private int plannerMaxTokens = 1024;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public boolean isLlmPlannerEnabled() { return llmPlannerEnabled; }
        public void setLlmPlannerEnabled(boolean llmPlannerEnabled) { this.llmPlannerEnabled = llmPlannerEnabled; }
        public int getMaxSteps() { return maxSteps; }
        public void setMaxSteps(int maxSteps) {
            this.maxSteps = Math.max(2, Math.min(4, maxSteps));
        }
        public Duration getPlannerTimeout() { return plannerTimeout; }
        public void setPlannerTimeout(Duration plannerTimeout) {
            if (plannerTimeout == null || plannerTimeout.compareTo(MIN_PLANNER_TIMEOUT) < 0) {
                this.plannerTimeout = Duration.ofSeconds(5);
            } else if (plannerTimeout.compareTo(MAX_PLANNER_TIMEOUT) > 0) {
                this.plannerTimeout = MAX_PLANNER_TIMEOUT;
            } else {
                this.plannerTimeout = plannerTimeout;
            }
        }
        public int getPlannerMaxTokens() { return plannerMaxTokens; }
        public void setPlannerMaxTokens(int plannerMaxTokens) {
            this.plannerMaxTokens = Math.max(256, Math.min(2048, plannerMaxTokens));
        }
    }

    /** 生产级运行时治理：状态机、工具容错重试、三层冷外存、步级快照与四域舱壁配置。 */
    public static class Runtime {
        private static final Duration MIN_CKPT_TTL = Duration.ofMinutes(5);
        private static final Duration MAX_CKPT_TTL = Duration.ofDays(7);
        private static final Duration MIN_STEER_TTL = Duration.ofMinutes(1);
        private static final Duration MAX_STEER_TTL = Duration.ofMinutes(60);
        private static final Duration MIN_LEASE_TTL = Duration.ofSeconds(10);
        private static final Duration MAX_LEASE_TTL = Duration.ofSeconds(300);

        private boolean enabled = true;
        private int maxLoopSteps = 8;
        private int maxTokensPerRun = 16000;
        private long minRemainingBudgetMs = 1500L;
        private int toolRetryMaxAttempts = 2;
        private long toolRetryBaseBackoffMs = 200L;
        private int maxIdenticalToolCalls = 2;
        private int circuitBreakerThreshold = 3;
        private boolean offloadEnabled = true;
        private int offloadThresholdChars = 2400;
        private int offloadMaxChars = 65536;
        private int offloadPreviewChars = 360;
        private Duration checkpointTtl = Duration.ofHours(24);
        private int maxCheckpointsPerRun = 16;
        private int maxMemoryRuns = 256;
        private Duration steerTtl = Duration.ofMinutes(15);
        private Duration leaseTtl = Duration.ofSeconds(45);
        private Duration leaseRenewInterval = Duration.ofSeconds(15);
        private int maxActiveRunsPerUser = 2;
        private Bulkhead bulkhead = new Bulkhead();

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }

        public int getMaxLoopSteps() { return maxLoopSteps; }
        public void setMaxLoopSteps(int maxLoopSteps) {
            this.maxLoopSteps = Math.max(2, Math.min(20, maxLoopSteps));
        }

        public int getMaxTokensPerRun() { return maxTokensPerRun; }
        public void setMaxTokensPerRun(int maxTokensPerRun) {
            this.maxTokensPerRun = Math.max(2000, Math.min(128000, maxTokensPerRun));
        }

        public long getMinRemainingBudgetMs() { return minRemainingBudgetMs; }
        public void setMinRemainingBudgetMs(long minRemainingBudgetMs) {
            this.minRemainingBudgetMs = Math.max(300L, Math.min(10000L, minRemainingBudgetMs));
        }

        public int getToolRetryMaxAttempts() { return toolRetryMaxAttempts; }
        public void setToolRetryMaxAttempts(int toolRetryMaxAttempts) {
            this.toolRetryMaxAttempts = Math.max(0, Math.min(3, toolRetryMaxAttempts));
        }

        public long getToolRetryBaseBackoffMs() { return toolRetryBaseBackoffMs; }
        public void setToolRetryBaseBackoffMs(long toolRetryBaseBackoffMs) {
            this.toolRetryBaseBackoffMs = Math.max(50L, Math.min(2000L, toolRetryBaseBackoffMs));
        }

        public int getMaxIdenticalToolCalls() { return maxIdenticalToolCalls; }
        public void setMaxIdenticalToolCalls(int maxIdenticalToolCalls) {
            this.maxIdenticalToolCalls = Math.max(2, Math.min(6, maxIdenticalToolCalls));
        }

        public int getCircuitBreakerThreshold() { return circuitBreakerThreshold; }
        public void setCircuitBreakerThreshold(int circuitBreakerThreshold) {
            this.circuitBreakerThreshold = Math.max(2, Math.min(10, circuitBreakerThreshold));
        }

        public boolean isOffloadEnabled() { return offloadEnabled; }
        public void setOffloadEnabled(boolean offloadEnabled) { this.offloadEnabled = offloadEnabled; }

        public int getOffloadThresholdChars() { return offloadThresholdChars; }
        public void setOffloadThresholdChars(int offloadThresholdChars) {
            this.offloadThresholdChars = Math.max(200, Math.min(16000, offloadThresholdChars));
        }

        public int getOffloadMaxChars() { return offloadMaxChars; }
        public void setOffloadMaxChars(int offloadMaxChars) {
            this.offloadMaxChars = Math.max(4096, Math.min(262144, offloadMaxChars));
        }

        public int getOffloadPreviewChars() { return offloadPreviewChars; }
        public void setOffloadPreviewChars(int offloadPreviewChars) {
            this.offloadPreviewChars = Math.max(100, Math.min(1000, offloadPreviewChars));
        }

        public Duration getCheckpointTtl() { return checkpointTtl; }
        public void setCheckpointTtl(Duration checkpointTtl) {
            if (checkpointTtl == null || checkpointTtl.compareTo(MIN_CKPT_TTL) < 0) {
                this.checkpointTtl = Duration.ofHours(24);
            } else if (checkpointTtl.compareTo(MAX_CKPT_TTL) > 0) {
                this.checkpointTtl = MAX_CKPT_TTL;
            } else {
                this.checkpointTtl = checkpointTtl;
            }
        }

        public int getMaxCheckpointsPerRun() { return maxCheckpointsPerRun; }
        public void setMaxCheckpointsPerRun(int maxCheckpointsPerRun) {
            this.maxCheckpointsPerRun = Math.max(4, Math.min(64, maxCheckpointsPerRun));
        }

        public int getMaxMemoryRuns() { return maxMemoryRuns; }
        public void setMaxMemoryRuns(int maxMemoryRuns) {
            this.maxMemoryRuns = Math.max(16, Math.min(1024, maxMemoryRuns));
        }

        public Duration getSteerTtl() { return steerTtl; }
        public void setSteerTtl(Duration steerTtl) {
            if (steerTtl == null || steerTtl.compareTo(MIN_STEER_TTL) < 0) {
                this.steerTtl = Duration.ofMinutes(15);
            } else if (steerTtl.compareTo(MAX_STEER_TTL) > 0) {
                this.steerTtl = MAX_STEER_TTL;
            } else {
                this.steerTtl = steerTtl;
            }
        }

        public Duration getLeaseTtl() { return leaseTtl; }
        public void setLeaseTtl(Duration leaseTtl) {
            if (leaseTtl == null || leaseTtl.compareTo(MIN_LEASE_TTL) < 0) {
                this.leaseTtl = Duration.ofSeconds(45);
            } else if (leaseTtl.compareTo(MAX_LEASE_TTL) > 0) {
                this.leaseTtl = MAX_LEASE_TTL;
            } else {
                this.leaseTtl = leaseTtl;
            }
        }

        public Duration getLeaseRenewInterval() { return leaseRenewInterval; }
        public void setLeaseRenewInterval(Duration leaseRenewInterval) {
            if (leaseRenewInterval == null || leaseRenewInterval.compareTo(Duration.ofSeconds(3)) < 0) {
                this.leaseRenewInterval = Duration.ofSeconds(15);
            } else if (leaseRenewInterval.compareTo(Duration.ofSeconds(60)) > 0) {
                this.leaseRenewInterval = Duration.ofSeconds(60);
            } else {
                this.leaseRenewInterval = leaseRenewInterval;
            }
        }

        public int getMaxActiveRunsPerUser() { return maxActiveRunsPerUser; }
        public void setMaxActiveRunsPerUser(int maxActiveRunsPerUser) {
            this.maxActiveRunsPerUser = Math.max(1, Math.min(8, maxActiveRunsPerUser));
        }

        public Bulkhead getBulkhead() { return bulkhead; }
        public void setBulkhead(Bulkhead bulkhead) {
            this.bulkhead = bulkhead == null ? new Bulkhead() : bulkhead;
        }
    }

    /** 四域舱壁隔离参数配置。 */
    public static class Bulkhead {
        private DomainConfig interactiveQa = new DomainConfig(16, 32, 1500L, 2);
        private DomainConfig toolFanout = new DomainConfig(24, 48, 1000L, 2);
        private DomainConfig pptPipeline = new DomainConfig(2, 4, 500L, 5);
        private DomainConfig compareExperiment = new DomainConfig(2, 4, 1000L, 5);

        public DomainConfig getInteractiveQa() { return interactiveQa; }
        public void setInteractiveQa(DomainConfig interactiveQa) {
            this.interactiveQa = interactiveQa == null ? new DomainConfig(16, 32, 1500L, 2) : interactiveQa;
        }

        public DomainConfig getToolFanout() { return toolFanout; }
        public void setToolFanout(DomainConfig toolFanout) {
            this.toolFanout = toolFanout == null ? new DomainConfig(24, 48, 1000L, 2) : toolFanout;
        }

        public DomainConfig getPptPipeline() { return pptPipeline; }
        public void setPptPipeline(DomainConfig pptPipeline) {
            this.pptPipeline = pptPipeline == null ? new DomainConfig(2, 4, 500L, 5) : pptPipeline;
        }

        public DomainConfig getCompareExperiment() { return compareExperiment; }
        public void setCompareExperiment(DomainConfig compareExperiment) {
            this.compareExperiment = compareExperiment == null ? new DomainConfig(2, 4, 1000L, 5) : compareExperiment;
        }
    }

    /** 单个舱壁域并发、排队与 Retry-After 参数。 */
    public static class DomainConfig {
        private int maxConcurrent;
        private int maxQueueWaiters;
        private long acquireTimeoutMs;
        private int retryAfterSeconds;

        public DomainConfig() {
            this(8, 16, 1000L, 2);
        }

        public DomainConfig(int maxConcurrent, int maxQueueWaiters, long acquireTimeoutMs, int retryAfterSeconds) {
            setMaxConcurrent(maxConcurrent);
            setMaxQueueWaiters(maxQueueWaiters);
            setAcquireTimeoutMs(acquireTimeoutMs);
            setRetryAfterSeconds(retryAfterSeconds);
        }

        public int getMaxConcurrent() { return maxConcurrent; }
        public void setMaxConcurrent(int maxConcurrent) {
            this.maxConcurrent = Math.max(1, Math.min(128, maxConcurrent));
        }

        public int getMaxQueueWaiters() { return maxQueueWaiters; }
        public void setMaxQueueWaiters(int maxQueueWaiters) {
            this.maxQueueWaiters = Math.max(0, Math.min(256, maxQueueWaiters));
        }

        public long getAcquireTimeoutMs() { return acquireTimeoutMs; }
        public void setAcquireTimeoutMs(long acquireTimeoutMs) {
            this.acquireTimeoutMs = Math.max(50L, Math.min(30000L, acquireTimeoutMs));
        }

        public int getRetryAfterSeconds() { return retryAfterSeconds; }
        public void setRetryAfterSeconds(int retryAfterSeconds) {
            this.retryAfterSeconds = Math.max(1, Math.min(60, retryAfterSeconds));
        }
    }

    /** 声明级知识图谱忠实度核验（KG-FVA）与 CRAG 检索门控配置。 */
    public static class Faithfulness {
        private boolean enabled = true;
        private boolean autoRepairSyncEnabled = false;
        private boolean cragEnabled = true;
        private double cragCorrectThreshold = 0.62;
        private double cragAmbiguousThreshold = 0.35;
        private boolean streamPatchEnabled = true;
        private long streamPatchMinRemainingMs = 4000L;
        private long streamPatchTimeoutMs = 6000L;
        private boolean wrongAnalysisGuardEnabled = true;

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }

        public boolean isAutoRepairSyncEnabled() { return autoRepairSyncEnabled; }
        public void setAutoRepairSyncEnabled(boolean autoRepairSyncEnabled) {
            this.autoRepairSyncEnabled = autoRepairSyncEnabled;
        }

        public boolean isCragEnabled() { return cragEnabled; }
        public void setCragEnabled(boolean cragEnabled) { this.cragEnabled = cragEnabled; }

        public double getCragCorrectThreshold() { return cragCorrectThreshold; }
        public void setCragCorrectThreshold(double cragCorrectThreshold) {
            if (Double.isFinite(cragCorrectThreshold)) {
                this.cragCorrectThreshold = Math.max(0.2, Math.min(0.95, cragCorrectThreshold));
            }
        }

        public double getCragAmbiguousThreshold() { return cragAmbiguousThreshold; }
        public void setCragAmbiguousThreshold(double cragAmbiguousThreshold) {
            if (Double.isFinite(cragAmbiguousThreshold)) {
                this.cragAmbiguousThreshold = Math.max(0.05, Math.min(0.9, cragAmbiguousThreshold));
            }
        }

        public boolean isStreamPatchEnabled() { return streamPatchEnabled; }
        public void setStreamPatchEnabled(boolean streamPatchEnabled) {
            this.streamPatchEnabled = streamPatchEnabled;
        }

        public long getStreamPatchMinRemainingMs() { return streamPatchMinRemainingMs; }
        public void setStreamPatchMinRemainingMs(long streamPatchMinRemainingMs) {
            this.streamPatchMinRemainingMs = Math.max(500L, Math.min(60000L, streamPatchMinRemainingMs));
        }

        public long getStreamPatchTimeoutMs() { return streamPatchTimeoutMs; }
        public void setStreamPatchTimeoutMs(long streamPatchTimeoutMs) {
            this.streamPatchTimeoutMs = Math.max(1000L, Math.min(30000L, streamPatchTimeoutMs));
        }

        public boolean isWrongAnalysisGuardEnabled() { return wrongAnalysisGuardEnabled; }
        public void setWrongAnalysisGuardEnabled(boolean wrongAnalysisGuardEnabled) {
            this.wrongAnalysisGuardEnabled = wrongAnalysisGuardEnabled;
        }
    }

    /** 学情感知双通道自适应元认知支架（LAS-SRL）配置。 */
    public static class Scaffolding {
        private static final Duration MIN_TIMEOUT = Duration.ofMillis(100);
        private static final Duration MAX_TIMEOUT = Duration.ofMillis(2000);

        private boolean signalEnabled = true;
        private Duration signalTimeout = Duration.ofMillis(400);
        private int maxProbeTurns = 2;
        private boolean autoZpdProbeEnabled = true;
        private boolean episodicMemoryEnabled = true;

        public boolean isEpisodicMemoryEnabled() { return episodicMemoryEnabled; }
        public void setEpisodicMemoryEnabled(boolean episodicMemoryEnabled) {
            this.episodicMemoryEnabled = episodicMemoryEnabled;
        }

        public boolean isSignalEnabled() { return signalEnabled; }
        public void setSignalEnabled(boolean signalEnabled) { this.signalEnabled = signalEnabled; }

        public Duration getSignalTimeout() { return signalTimeout; }
        public void setSignalTimeout(Duration signalTimeout) {
            if (signalTimeout == null || signalTimeout.compareTo(MIN_TIMEOUT) < 0) {
                this.signalTimeout = Duration.ofMillis(400);
            } else if (signalTimeout.compareTo(MAX_TIMEOUT) > 0) {
                this.signalTimeout = MAX_TIMEOUT;
            } else {
                this.signalTimeout = signalTimeout;
            }
        }

        public int getMaxProbeTurns() { return maxProbeTurns; }
        public void setMaxProbeTurns(int maxProbeTurns) {
            this.maxProbeTurns = Math.max(1, Math.min(5, maxProbeTurns));
        }

        public boolean isAutoZpdProbeEnabled() { return autoZpdProbeEnabled; }
        public void setAutoZpdProbeEnabled(boolean autoZpdProbeEnabled) {
            this.autoZpdProbeEnabled = autoZpdProbeEnabled;
        }
    }
}
