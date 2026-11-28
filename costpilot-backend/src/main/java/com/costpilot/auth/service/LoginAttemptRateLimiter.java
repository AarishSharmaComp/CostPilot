package com.costpilot.auth.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/** A bounded, process-local fixed-window limiter for failed login attempts. */
@Component
public class LoginAttemptRateLimiter {

    private final int ipMaxAttempts;
    private final int emailMaxAttempts;
    private final int maxTrackedIdentifiers;
    private final long windowNanos;
    private final LongSupplier ticker;
    private final Map<Identifier, Bucket> buckets = new LinkedHashMap<>();

    @Autowired
    public LoginAttemptRateLimiter(
            @Value("${costpilot.auth.rate-limit.ip-max-attempts:30}") int ipMaxAttempts,
            @Value("${costpilot.auth.rate-limit.email-max-attempts:5}") int emailMaxAttempts,
            @Value("${costpilot.auth.rate-limit.window:15m}") Duration window,
            @Value("${costpilot.auth.rate-limit.max-tracked-identifiers:20000}")
            int maxTrackedIdentifiers
    ) {
        this(ipMaxAttempts, emailMaxAttempts, window, maxTrackedIdentifiers, System::nanoTime);
    }

    LoginAttemptRateLimiter(
            int ipMaxAttempts,
            int emailMaxAttempts,
            Duration window,
            int maxTrackedIdentifiers,
            LongSupplier ticker
    ) {
        if (ipMaxAttempts < 1 || emailMaxAttempts < 1) {
            throw new IllegalArgumentException("Login attempt limits must be positive");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("Login rate-limit window must be positive");
        }
        if (maxTrackedIdentifiers < 2) {
            throw new IllegalArgumentException("At least two rate-limit identifiers must be trackable");
        }
        if (ticker == null) {
            throw new IllegalArgumentException("Ticker is required");
        }
        this.ipMaxAttempts = ipMaxAttempts;
        this.emailMaxAttempts = emailMaxAttempts;
        this.windowNanos = window.toNanos();
        this.maxTrackedIdentifiers = maxTrackedIdentifiers;
        this.ticker = ticker;
    }

    /**
     * Reserves one attempt against both the source IP and normalized email.
     * The returned reservation must be closed; failed authentication retains
     * the count while success or an unexpected server error releases it.
     */
    public Attempt tryAcquire(String sourceIp, String email) {
        String normalizedIp = normalizeIp(sourceIp);
        String normalizedEmail = EmailAddress.normalize(email);
        if (normalizedEmail.length() > 254) {
            return null;
        }

        Identifier ipIdentifier = new Identifier(IdentifierType.IP, normalizedIp);
        Identifier emailIdentifier = new Identifier(IdentifierType.EMAIL, normalizedEmail);
        long now = ticker.getAsLong();

        synchronized (this) {
            removeExpiredBuckets(now);
            Bucket ipBucket = buckets.get(ipIdentifier);
            Bucket emailBucket = buckets.get(emailIdentifier);

            if (atLimit(ipBucket, ipMaxAttempts) || atLimit(emailBucket, emailMaxAttempts)) {
                return null;
            }

            int newIdentifiers = (ipBucket == null ? 1 : 0) + (emailBucket == null ? 1 : 0);
            if (buckets.size() + newIdentifiers > maxTrackedIdentifiers) {
                // Fail closed rather than evicting an active counter and allowing bypass.
                return null;
            }

            if (ipBucket == null) {
                ipBucket = new Bucket(now);
                buckets.put(ipIdentifier, ipBucket);
            }
            if (emailBucket == null) {
                emailBucket = new Bucket(now);
                buckets.put(emailIdentifier, emailBucket);
            }
            ipBucket.attempts++;
            emailBucket.attempts++;
            return new Attempt(this, ipIdentifier, ipBucket, emailIdentifier, emailBucket);
        }
    }

    private boolean atLimit(Bucket bucket, int limit) {
        return bucket != null && bucket.attempts >= limit;
    }

    private void removeExpiredBuckets(long now) {
        Iterator<Map.Entry<Identifier, Bucket>> iterator = buckets.entrySet().iterator();
        while (iterator.hasNext()) {
            Bucket bucket = iterator.next().getValue();
            if (now - bucket.windowStartedAtNanos >= windowNanos) {
                iterator.remove();
            }
        }
    }

    private synchronized void release(
            Identifier ipIdentifier,
            Bucket ipBucket,
            Identifier emailIdentifier,
            Bucket emailBucket
    ) {
        releaseOne(ipIdentifier, ipBucket);
        releaseOne(emailIdentifier, emailBucket);
    }

    private void releaseOne(Identifier identifier, Bucket reservedBucket) {
        if (buckets.get(identifier) != reservedBucket) {
            return;
        }
        reservedBucket.attempts--;
        if (reservedBucket.attempts == 0) {
            buckets.remove(identifier);
        }
    }

    synchronized int trackedIdentifierCount() {
        return buckets.size();
    }

    private static String normalizeIp(String sourceIp) {
        if (sourceIp == null || sourceIp.isBlank()) {
            return "unknown";
        }
        String normalized = sourceIp.strip().toLowerCase(Locale.ROOT);
        return normalized.length() <= 128 ? normalized : "invalid-source-address";
    }

    private enum IdentifierType {
        IP,
        EMAIL
    }

    private record Identifier(IdentifierType type, String value) {
    }

    private static final class Bucket {
        private final long windowStartedAtNanos;
        private int attempts;

        private Bucket(long windowStartedAtNanos) {
            this.windowStartedAtNanos = windowStartedAtNanos;
        }
    }

    public static final class Attempt implements AutoCloseable {

        private final LoginAttemptRateLimiter limiter;
        private final Identifier ipIdentifier;
        private final Bucket ipBucket;
        private final Identifier emailIdentifier;
        private final Bucket emailBucket;
        private boolean completed;

        private Attempt(
                LoginAttemptRateLimiter limiter,
                Identifier ipIdentifier,
                Bucket ipBucket,
                Identifier emailIdentifier,
                Bucket emailBucket
        ) {
            this.limiter = limiter;
            this.ipIdentifier = ipIdentifier;
            this.ipBucket = ipBucket;
            this.emailIdentifier = emailIdentifier;
            this.emailBucket = emailBucket;
        }

        /** Retain the reservation because authentication failed. */
        public synchronized void recordFailure() {
            completed = true;
        }

        /** Release the reservation after successful authentication. */
        public synchronized void recordSuccess() {
            if (!completed) {
                limiter.release(ipIdentifier, ipBucket, emailIdentifier, emailBucket);
                completed = true;
            }
        }

        @Override
        public synchronized void close() {
            if (!completed) {
                limiter.release(ipIdentifier, ipBucket, emailIdentifier, emailBucket);
                completed = true;
            }
        }
    }
}
