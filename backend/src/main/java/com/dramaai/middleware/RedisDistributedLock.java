package com.dramaai.middleware;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "dramaai.redis.enabled", havingValue = "true")
public class RedisDistributedLock implements DistributedLock {
    private static final Logger LOG = LoggerFactory.getLogger(RedisDistributedLock.class);
    static final RedisScript<Long> RELEASE = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;

    public RedisDistributedLock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Optional<Lease> acquire(String key, Duration ttl) {
        String redisKey = "dramaai:lock:" + key;
        String value = UUID.randomUUID().toString();
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(redisKey, value, ttl))) {
            return Optional.empty();
        }
        return Optional.of(() -> {
            try {
                redis.execute(RELEASE, List.of(redisKey), value);
            } catch (DataAccessException exception) {
                LOG.warn("Redis lease release failed; TTL will expire it ({})", exception.getClass().getSimpleName());
            }
        });
    }
}
