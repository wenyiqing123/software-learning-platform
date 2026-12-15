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
}
