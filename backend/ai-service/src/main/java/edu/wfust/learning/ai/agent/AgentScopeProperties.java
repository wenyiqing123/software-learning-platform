package edu.wfust.learning.ai.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * AgentScope Java 2.0.5 运行时配置属性。
 */
@ConfigurationProperties(prefix = "agentscope")
public class AgentScopeProperties {
    private boolean enabled = true;
    private int maxIters = 6;
    private int toolOutputMaxChars = 2400;
    private Session session = new Session();
    private Compaction compaction = new Compaction();
    private Hitl hitl = new Hitl();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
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
                this.ttl = Duration.ofHours(24);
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

    /** 多轮上下文自动压缩配置。 */
    public static class Compaction {
        private boolean enabled = true;
        private int maxMessages = 12;
        private int maxChars = 12000;
        private int keepRecentMessages = 6;
        private int maxSummaryChars = 1800;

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
}
