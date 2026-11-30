package edu.wfust.learning.platform.cache;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisCacheClientTest {

    @SuppressWarnings("unchecked")
    @Test
    void readsWritesClearsCorruptedJsonAndDegradesSafelyOnRedisErrors() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        var json = JsonMapper.builder().build();
        var client = new RedisCacheClient(redis, json, true);

        // 1. 正常写入带 TTL（含抖动）与读取反序列化
        client.set(RedisKeys.courseCatalog(), List.of("SE-101"), Duration.ofMinutes(5));
        verify(ops).set(eq(RedisKeys.courseCatalog()), eq("[\"SE-101\"]"), any(Duration.class));

        when(ops.get(RedisKeys.courseCatalog())).thenReturn("[\"SE-101\"]");
        assertThat(client.get(RedisKeys.courseCatalog(), new TypeReference<List<String>>() { }))
                .contains(List.of("SE-101"));

        // 2. 损坏 JSON 自动删除脏 key 并回退 empty
        String badKey = RedisKeys.dashboardOverview(7L);
        when(ops.get(badKey)).thenReturn("{corrupted");
        assertThat(client.get(badKey, String.class)).isEmpty();
        verify(redis).delete(badKey);

        // 3. Redis 故障时静默降级返回 empty，不抛出异常
        doThrow(new RuntimeException("redis down")).when(ops).get(RedisKeys.recommendation(9L));
        assertThat(client.getString(RedisKeys.recommendation(9L))).isEmpty();
    }

    @SuppressWarnings("unchecked")
    @Test
    void enforcesLockOwnershipWithoutLuaAndBumpsLogicalVersion() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        var client = new RedisCacheClient(redis, JsonMapper.builder().build(), true);

        String lockKey = RedisKeys.outboxRelayLock();
        when(ops.setIfAbsent(lockKey, "owner-1", Duration.ofSeconds(3))).thenReturn(true);
        assertThat(client.tryLock(lockKey, "owner-1", Duration.ofSeconds(3))).isTrue();

        // 归属不一致时不可误删其他节点的锁
        when(ops.get(lockKey)).thenReturn("owner-2");
        client.unlock(lockKey, "owner-1");
        verify(redis, never()).delete(lockKey);

        // 归属一致时仅用 +del 删除
        when(ops.get(lockKey)).thenReturn("owner-1");
        client.unlock(lockKey, "owner-1");
        verify(redis).delete(lockKey);

        // bumpVersion 通过 setString 实现 O(1) 失效
        client.bumpVersion(RedisKeys.teachingDashboardVersion());
        verify(ops).set(eq(RedisKeys.teachingDashboardVersion()), anyString(), eq(Duration.ofHours(24)));

        // Redis tryLock 异常时降级放行以免阻塞 Outbox 投递
        when(ops.setIfAbsent(eq(lockKey), anyString(), any(Duration.class))).thenThrow(new RuntimeException("timeout"));
        assertThat(client.tryLock(lockKey, "owner-3", Duration.ofSeconds(3))).isTrue();
    }
}
