package edu.wfust.learning.ai.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AgentScope Java 2.0.5 运行时配置属性。
 */
@ConfigurationProperties(prefix = "agentscope")
public class AgentScopeProperties {
    private boolean enabled = true;
    private int maxIters = 6;
    private int toolOutputMaxChars = 2400;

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
}
