package edu.wfust.learning.ai.agent;

import io.agentscope.core.state.AgentStateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 注册 AgentScope 会话持久化存储 Bean：
 * 支持 agentscope.session.store=redis|memory 动态切换；
 * 当未装配 StringRedisTemplate 或配置为 memory 时平滑退回有界内存存储。
 */
@Configuration
public class AgentStateStoreConfiguration {
    private static final Logger log = LoggerFactory.getLogger(AgentStateStoreConfiguration.class);

    @Bean
    public AgentStateStore agentStateStore(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider
    ) {
        AgentScopeProperties.Session session = properties == null
                ? new AgentScopeProperties.Session()
                : properties.getSession();
        BoundedInMemoryAgentStateStore memoryStore = new BoundedInMemoryAgentStateStore(
                session.getTtl(), session.getMaxEntryBytes(), session.getMaxMemorySessions());

        StringRedisTemplate redis = redisProvider == null ? null : redisProvider.getIfAvailable();
        if ("memory".equalsIgnoreCase(session.getStore()) || redis == null) {
            log.info("Using BoundedInMemoryAgentStateStore (store={}, redisAvailable={})",
                    session.getStore(), redis != null);
            return memoryStore;
        }
        return new AclSafeRedisAgentStateStore(redis, session, memoryStore);
    }

    @Bean
    public HitlProposalStore hitlProposalStore(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider
    ) {
        AgentScopeProperties.Session session = properties == null
                ? new AgentScopeProperties.Session()
                : properties.getSession();
        AgentScopeProperties.Hitl hitl = properties == null
                ? new AgentScopeProperties.Hitl()
                : properties.getHitl();
        BoundedInMemoryHitlProposalStore memoryStore = new BoundedInMemoryHitlProposalStore(
                hitl.getMaxMemoryProposals(), java.time.Clock.systemUTC());

        StringRedisTemplate redis = redisProvider == null ? null : redisProvider.getIfAvailable();
        if ("memory".equalsIgnoreCase(session.getStore()) || redis == null) {
            log.info("Using BoundedInMemoryHitlProposalStore (store={}, redisAvailable={})",
                    session.getStore(), redis != null);
            return memoryStore;
        }
        return new AclSafeRedisHitlProposalStore(redis, session, hitl, memoryStore);
    }
}
