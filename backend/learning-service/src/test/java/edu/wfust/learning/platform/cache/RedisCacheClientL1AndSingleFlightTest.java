package edu.wfust.learning.platform.cache;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisCacheClientL1AndSingleFlightTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void l1ServesHotReadsWithoutHittingRedisAndEvictsOnDelete() {
        var store = new ConcurrentHashMap<String, String>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            store.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(redis.delete(anyString())).thenAnswer(inv -> store.remove(inv.getArgument(0, String.class)) != null);

        var cache = new RedisCacheClient(redis, json, true, true);
        cache.setString("slp:k1", "val1", Duration.ofMinutes(5));

        assertThat(cache.getString("slp:k1")).contains("val1");
        assertThat(cache.getString("slp:k1")).contains("val1");
        verify(ops, times(0)).get("slp:k1");

        cache.delete("slp:k1");
        assertThat(cache.getString("slp:k1")).isEmpty();
        verify(ops, times(1)).get("slp:k1");
    }

    @Test
    void singleFlightCoalescesTwentyConcurrentMissesIntoOneLoaderExecution() throws Exception {
        var store = new ConcurrentHashMap<String, String>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            store.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));

        var cache = new RedisCacheClient(redis, json, true, true);
        var loaderCalls = new AtomicInteger(0);
        var startGate = new CountDownLatch(1);
        var results = new CopyOnWriteArrayList<String>();

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 20; i++) {
                futures.add(pool.submit(() -> {
                    try {
                        startGate.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    String val = cache.getOrLoad("slp:hot:item", String.class, Duration.ofMinutes(1), () -> {
                        loaderCalls.incrementAndGet();
                        try { Thread.sleep(80); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                        return "computed-once";
                    });
                    results.add(val);
                }));
            }
            startGate.countDown();
            for (var f : futures) f.get();
        }

        assertThat(loaderCalls.get()).isEqualTo(1);
        assertThat(results).hasSize(20).containsOnly("computed-once");
    }
}
