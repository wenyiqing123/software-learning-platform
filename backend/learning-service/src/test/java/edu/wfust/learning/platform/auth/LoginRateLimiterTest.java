package edu.wfust.learning.platform.auth;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginRateLimiterTest {

    @Test
    void blocksAfterConsecutiveFailuresAndResetsOnSuccessfulLoginOrWindowExpiry() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-30T10:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };

        var limiter = new LoginRateLimiter((RedisCacheClient) null, mutableClock, 3, Duration.ofMinutes(5));
        for (int i = 0; i < 3; i++) {
            assertThatCode(() -> limiter.checkAllowed("StudentOne")).doesNotThrowAnyException();
            limiter.recordFailure("studentone");
        }

        assertThatThrownBy(() -> limiter.checkAllowed("STUDENTONE"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> org.assertj.core.api.Assertions.assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        // 其他账号不受影响
        assertThatCode(() -> limiter.checkAllowed("otherUser")).doesNotThrowAnyException();

        // 登录成功清零计数
        limiter.clearFailures("studentone");
        assertThatCode(() -> limiter.checkAllowed("studentone")).doesNotThrowAnyException();

        // 时间窗过期自动解锁
        for (int i = 0; i < 3; i++) {
            limiter.recordFailure("studenttwo");
        }
        assertThatThrownBy(() -> limiter.checkAllowed("studenttwo"))
                .isInstanceOf(ResponseStatusException.class);
        now.set(now.get().plus(Duration.ofMinutes(6)));
        assertThatCode(() -> limiter.checkAllowed("studenttwo")).doesNotThrowAnyException();
    }

    @Test
    void recordFailureIsAtomicUnderConcurrencyAndPreservesBlockedBucketWhenOversized() throws Exception {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-08T00:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };

        int maxFailures = 10;
        var limiter = new LoginRateLimiter((RedisCacheClient) null, mutableClock, maxFailures, Duration.ofMinutes(5));
        int threads = 16;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    limiter.recordFailure("concurrentUser");
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            for (var future : futures) {
                future.get();
            }
        }
        assertThatThrownBy(() -> limiter.checkAllowed("concurrentUser"))
                .isInstanceOf(ResponseStatusException.class);

        // 先构造早过期冷桶填充超 4096 上限，热点目标桶 windowEndMillis 更新（靠后）且不应被全清放行
        for (int i = 0; i < 4100; i++) {
            limiter.recordFailure("cold-user-" + i);
        }
        now.set(now.get().plus(Duration.ofSeconds(10)));
        for (int i = 0; i < maxFailures; i++) {
            limiter.recordFailure("hotBlockedUser");
        }
        // 继续触发超限驱逐冷桶
        for (int i = 0; i < 1200; i++) {
            limiter.recordFailure("cold-user-extra-" + i);
        }
        assertThatThrownBy(() -> limiter.checkAllowed("hotBlockedUser"))
                .isInstanceOf(ResponseStatusException.class);
    }
}
