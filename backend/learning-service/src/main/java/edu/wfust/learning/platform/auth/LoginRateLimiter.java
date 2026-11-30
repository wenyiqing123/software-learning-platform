package edu.wfust.learning.platform.auth;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于 Redis（与本地有界内存兜底）的登录失败限流器：
 * 仅使用 +get / +set / +del 基础指令，符合生产 ACL 约束；
 * 连续登录失败达到阈值后在时间窗内拒绝尝试，成功登录后清零计数。
 */
@Component
public class LoginRateLimiter {
    private static final int MAX_LOCAL_BUCKETS = 4096;

    private final RedisCacheClient cache;
    private final Clock clock;
    private final int maxFailures;
    private final Duration window;
    private final ConcurrentHashMap<String, FailureState> localStates = new ConcurrentHashMap<>();

    @Autowired
    public LoginRateLimiter(
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectProvider<Clock> clockProvider,
            @Value("${slp.auth.login-max-failures:10}") int maxFailures,
            @Value("${slp.auth.login-window-minutes:5}") long windowMinutes) {
        this(
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                clockProvider == null || clockProvider.getIfAvailable() == null ? Clock.systemUTC() : clockProvider.getIfAvailable(),
                maxFailures,
                Duration.ofMinutes(Math.max(1L, windowMinutes))
        );
    }

    LoginRateLimiter(RedisCacheClient cache, Clock clock, int maxFailures, Duration window) {
        this.cache = cache;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.maxFailures = Math.max(1, maxFailures);
        this.window = (window == null || window.isZero() || window.isNegative()) ? Duration.ofMinutes(5) : window;
    }

    public void checkAllowed(String username) {
        String key = keyFor(username);
        if (key == null) {
            return;
        }
        long nowMs = clock.millis();
        FailureState state = readActiveState(key, nowMs);
        if (state != null && state.count() >= maxFailures) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "登录尝试过于频繁，请稍后再试");
        }
    }

    public void recordFailure(String username) {
        String key = keyFor(username);
        if (key == null) {
            return;
        }
        long nowMs = clock.millis();
        cleanupLocalIfOversized(nowMs);
        FailureState current = readActiveState(key, nowMs);
        long windowEndMs = current != null ? current.windowEndMillis() : nowMs + window.toMillis();
        int nextCount = current != null ? current.count() + 1 : 1;
        FailureState updated = new FailureState(nextCount, windowEndMs);

        localStates.put(key, updated);
        long remainingMs = Math.max(1000L, windowEndMs - nowMs);
        if (cache != null) {
            cache.set(key, updated, Duration.ofMillis(remainingMs));
        }
    }

    public void clearFailures(String username) {
        String key = keyFor(username);
        if (key == null) {
            return;
        }
        localStates.remove(key);
        if (cache != null) {
            cache.delete(key);
        }
    }

    private FailureState readActiveState(String key, long nowMs) {
        FailureState best = null;
        FailureState local = localStates.get(key);
        if (local != null) {
            if (local.windowEndMillis() > nowMs) {
                best = local;
            } else {
                localStates.remove(key, local);
            }
        }
        if (cache != null && cache.isAvailable()) {
            FailureState remote = cache.get(key, FailureState.class).orElse(null);
            if (remote != null && remote.windowEndMillis() > nowMs) {
                if (best == null || remote.count() > best.count()) {
                    best = remote;
                }
            }
        }
        return best;
    }

    private void cleanupLocalIfOversized(long nowMs) {
        if (localStates.size() > MAX_LOCAL_BUCKETS) {
            localStates.entrySet().removeIf(entry -> entry.getValue().windowEndMillis() <= nowMs);
            if (localStates.size() > MAX_LOCAL_BUCKETS) {
                localStates.clear();
            }
        }
    }

    private static String keyFor(String username) {
        if (username == null || username.isBlank()) {
            return null;
        }
        String normalized = username.trim().toLowerCase(Locale.ROOT);
        return RedisKeys.loginFailure(RedisKeys.sha256Hex(normalized));
    }

    public record FailureState(int count, long windowEndMillis) { }
}
