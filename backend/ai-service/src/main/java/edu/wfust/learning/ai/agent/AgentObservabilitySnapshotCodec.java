package edu.wfust.learning.ai.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 协作者：集中管理 AgentObservabilityStore Redis 脱敏快照的 JSON 编解码与容错策略，
 * 避免序列化配置分散在 2,800+ 行存储类内部（兼容未知历史扩展字段）。
 */
final class AgentObservabilitySnapshotCodec {
    private final ObjectMapper mapper;

    AgentObservabilitySnapshotCodec(ObjectMapper baseMapper) {
        this.mapper = (baseMapper == null ? new ObjectMapper() : baseMapper.copy())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, false);
    }

    String encode(Object snapshot) throws JsonProcessingException {
        return mapper.writeValueAsString(snapshot);
    }

    <T> T decode(String rawJson, Class<T> type) throws JsonProcessingException {
        if (rawJson == null || rawJson.isBlank()) {
            return null;
        }
        return mapper.readValue(rawJson, type);
    }
}
