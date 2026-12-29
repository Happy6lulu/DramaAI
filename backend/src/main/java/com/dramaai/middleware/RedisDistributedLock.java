package com.dramaai.middleware;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "dramaai.redis.enabled", havingValue = "true")
public class RedisDistributedLock implements DistributedLock {
    private static final Logger LOG = LoggerFactory.getLogger(RedisDistributedLock.class);
    private final RedissonClient redisson;

    public RedisDistributedLock(RedissonClient redisson) {
        this.redisson = redisson;
    }

    @Override
    public Optional<Lease> acquire(String key, Duration waitTime) {
        RLock lock = redisson.getLock("dramaai:lock:" + key);
        try {
            // The overload without leaseTime enables the watchdog.
            return lock.tryLock(waitTime.toMillis(), TimeUnit.MILLISECONDS)
                    ? Optional.of(new OwnedLease(lock)) : Optional.empty();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static final class OwnedLease implements Lease {
        private final RLock lock;
        private final Thread owner = Thread.currentThread();
        private boolean closed;

        private OwnedLease(RLock lock) {
            this.lock = lock;
        }

        @Override
        public void close() {
            if (Thread.currentThread() != owner || closed) {
                return;
            }
            closed = true;
            try {
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            } catch (RedisException | IllegalMonitorStateException exception) {
                LOG.warn("Redisson lock release failed ({})", exception.getClass().getSimpleName());
            }
        }
    }
}
