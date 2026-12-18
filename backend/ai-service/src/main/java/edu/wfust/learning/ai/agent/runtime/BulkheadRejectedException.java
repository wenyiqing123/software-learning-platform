package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.AiFailure;
import org.springframework.http.HttpStatus;

/**
 * 舱壁满载或用户并发槽位超限异常（映射为 HTTP 429 Too Many Requests + Retry-After）。
 */
public class BulkheadRejectedException extends AiFailure {
    private final BulkheadDomain domain;
    private final int retryAfterSeconds;

    public BulkheadRejectedException(
            BulkheadDomain domain,
            String code,
            String message,
            int retryAfterSeconds
    ) {
        super(HttpStatus.TOO_MANY_REQUESTS, code, message, true);
        this.domain = domain;
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public BulkheadDomain domain() {
        return domain;
    }

    public int retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
