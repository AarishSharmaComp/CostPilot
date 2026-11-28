package com.costpilot.auth.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class LoginAttemptRateLimiterTest {

    @Test
    void limitsFailedAttemptsPerIpAcrossDifferentEmails() {
        LoginAttemptRateLimiter limiter = limiter(2, 10, 100, new AtomicLong());
        fail(limiter, "192.0.2.10", "first@example.com");
        fail(limiter, "192.0.2.10", "second@example.com");

        assertNull(limiter.tryAcquire("192.0.2.10", "third@example.com"));
        LoginAttemptRateLimiter.Attempt fromOtherIp =
                limiter.tryAcquire("192.0.2.11", "third@example.com");
        assertNotNull(fromOtherIp);
        fromOtherIp.recordSuccess();
    }

    @Test
    void limitsNormalizedEmailAcrossIpsAndInputCasing() {
        LoginAttemptRateLimiter limiter = limiter(10, 2, 100, new AtomicLong());
        fail(limiter, "192.0.2.10", "User@Example.com");
        fail(limiter, "192.0.2.11", " user@example.COM ");

        assertNull(limiter.tryAcquire("192.0.2.12", "USER@example.com"));
    }

    @Test
    void countersExpireAtTheConfiguredWindowBoundary() {
        AtomicLong ticker = new AtomicLong();
        LoginAttemptRateLimiter limiter = new LoginAttemptRateLimiter(
                2, 1, Duration.ofSeconds(10), 100, ticker::get
        );
        fail(limiter, "192.0.2.10", "user@example.com");

        ticker.set(Duration.ofSeconds(9).toNanos());
        assertNull(limiter.tryAcquire("192.0.2.11", "USER@example.com"));

        ticker.set(Duration.ofSeconds(10).toNanos());
        LoginAttemptRateLimiter.Attempt afterExpiry =
                limiter.tryAcquire("192.0.2.11", "USER@example.com");
        assertNotNull(afterExpiry);
        afterExpiry.recordSuccess();
    }

    @Test
    void refusesNewIdentifiersAtCapacityInsteadOfEvictingActiveCounters() {
        LoginAttemptRateLimiter limiter = limiter(10, 10, 2, new AtomicLong());
        fail(limiter, "192.0.2.10", "first@example.com");

        assertNull(limiter.tryAcquire("192.0.2.11", "second@example.com"));
        assertEquals(2, limiter.trackedIdentifierCount());
    }

    @Test
    void concurrentAttemptsCannotExceedTheLimit() throws Exception {
        int requestCount = 32;
        LoginAttemptRateLimiter limiter = limiter(1, 1, 500, new AtomicLong());
        CountDownLatch ready = new CountDownLatch(requestCount);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(requestCount);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int index = 0; index < requestCount; index++) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    LoginAttemptRateLimiter.Attempt attempt =
                            limiter.tryAcquire("192.0.2.10", "same@example.com");
                    if (attempt == null) {
                        return false;
                    }
                    attempt.recordFailure();
                    attempt.close();
                    return true;
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            long admitted = 0;
            for (Future<Boolean> result : results) {
                if (result.get(10, TimeUnit.SECONDS)) {
                    admitted++;
                }
            }
            assertEquals(1, admitted);
        } finally {
            executor.shutdownNow();
        }
    }

    private static LoginAttemptRateLimiter limiter(
            int ipLimit,
            int emailLimit,
            int maxIdentifiers,
            AtomicLong ticker
    ) {
        return new LoginAttemptRateLimiter(
                ipLimit, emailLimit, Duration.ofMinutes(15), maxIdentifiers, ticker::get
        );
    }

    private static void fail(LoginAttemptRateLimiter limiter, String ip, String email) {
        LoginAttemptRateLimiter.Attempt attempt = limiter.tryAcquire(ip, email);
        assertNotNull(attempt);
        attempt.recordFailure();
        attempt.close();
    }
}
