package com.dramaai.middleware;

import java.time.Duration;
import java.util.Optional;

public interface DistributedLock {
    /**
     * Attempts to acquire the lock within the wait budget. The acquiring thread must close the lease.
     * A zero budget makes one immediate attempt.
     */
    Optional<Lease> acquire(String key, Duration waitTime);

    interface Lease extends AutoCloseable {
        @Override
        void close();
    }
}
