package com.dramaai.middleware;

import java.time.Duration;
import java.util.Optional;

public interface DistributedLock {
    Optional<Lease> acquire(String key, Duration ttl);

    interface Lease extends AutoCloseable {
        @Override
        void close();
    }
}
