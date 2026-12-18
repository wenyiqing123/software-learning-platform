package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;

/**
 * Agent 运行时治理核心组件装配配置：
 * 支持 {@code agentscope.session.store=redis|memory} 平滑降级，兼容无 Redis 单测与生产 Redis ACL 边界。
 */
@Configuration
public class AgentRuntimeConfiguration {
    private static final Logger log = LoggerFactory.getLogger(AgentRuntimeConfiguration.class);

    @Bean
    public ContextOffloadStore contextOffloadStore(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider
    ) {
        StringRedisTemplate redis = redisProvider == null ? null : redisProvider.getIfAvailable();
        return new AclSafeRedisContextOffloadStore(redis, properties);
    }

    @Bean
    public ToolRetryExecutor toolRetryExecutor(
            AgentScopeProperties properties,
            ObjectProvider<AgentObservabilityStore> observabilityProvider
    ) {
        AgentObservabilityStore obs = observabilityProvider == null ? null : observabilityProvider.getIfAvailable();
        return new ToolRetryExecutor(properties, obs);
    }

    @Bean
    public AgentRunCheckpointStore agentRunCheckpointStore(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider
    ) {
        AgentScopeProperties props = properties == null ? new AgentScopeProperties() : properties;
        BoundedInMemoryAgentRunCheckpointStore memoryStore = new BoundedInMemoryAgentRunCheckpointStore(
                props.getRuntime().getMaxMemoryRuns(), Clock.systemUTC());
        StringRedisTemplate redis = redisProvider == null ? null : redisProvider.getIfAvailable();
        if ("memory".equalsIgnoreCase(props.getSession().getStore()) || redis == null) {
            log.info("Using BoundedInMemoryAgentRunCheckpointStore (store={}, redisAvailable={})",
                    props.getSession().getStore(), redis != null);
            return memoryStore;
        }
        return new AclSafeRedisAgentRunCheckpointStore(redis, props, memoryStore, Clock.systemUTC());
    }

    @Bean
    public ActiveRunRegistry activeRunRegistry() {
        return new ActiveRunRegistry();
    }

    @Bean
    public MidRunSteeringCoordinator midRunSteeringCoordinator(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider,
            AgentRunCheckpointStore checkpointStore,
            ActiveRunRegistry activeRunRegistry,
            ObjectProvider<AgentObservabilityStore> observabilityProvider
    ) {
        StringRedisTemplate redis = redisProvider == null ? null : redisProvider.getIfAvailable();
        AgentObservabilityStore obs = observabilityProvider == null ? null : observabilityProvider.getIfAvailable();
        return new MidRunSteeringCoordinator(redis, properties, checkpointStore, activeRunRegistry, obs);
    }

    @Bean
    public AgentBulkheadDispatcher agentBulkheadDispatcher(AgentScopeProperties properties) {
        return new AgentBulkheadDispatcher(properties);
    }

    @Bean
    public DistributedSessionLeaseManager distributedSessionLeaseManager(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider
    ) {
        StringRedisTemplate redis = redisProvider == null ? null : redisProvider.getIfAvailable();
        return new DistributedSessionLeaseManager(redis, properties);
    }
}
