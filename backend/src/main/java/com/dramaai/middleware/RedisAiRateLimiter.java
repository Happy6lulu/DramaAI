package com.dramaai.middleware;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@ConditionalOnProperty(name = "dramaai.redis.enabled", havingValue = "true")
public class RedisAiRateLimiter implements AiRateLimiter {
    // Use Redis time to keep the sliding window consistent across clients.
    static final RedisScript<Long> ACQUIRE = RedisScript.of("""
            local time = redis.call('TIME')
            local now = time[1] * 1000000 + time[2]
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - 1000000)
            if redis.call('ZCARD', KEYS[1]) < tonumber(ARGV[1]) then
                redis.call('ZADD', KEYS[1], now, ARGV[2])
                redis.call('PEXPIRE', KEYS[1], 1000)
                return 0
            end
            local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
            return math.max(1, math.ceil((oldest[2] + 1000000 - now) / 1000))
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Map<String, String> limits;
    private final Duration maxWait;

    public RedisAiRateLimiter(StringRedisTemplate redis,
                              @Value("${dramaai.redis.rate-limit.llm-qps}") int llm,
                              @Value("${dramaai.redis.rate-limit.image-qps}") int image,
                              @Value("${dramaai.redis.rate-limit.tts-qps}") int tts,
                              @Value("${dramaai.redis.rate-limit.max-wait}") Duration maxWait) {
        if (Math.min(llm, Math.min(image, tts)) < 1 || maxWait.isNegative()) {
            throw new IllegalArgumentException("AI QPS must be positive and max-wait nonnegative");
        }
        this.redis = redis;
        this.limits = Map.of("llm", Integer.toString(llm), "image", Integer.toString(image), "tts", Integer.toString(tts));
        this.maxWait = maxWait;
    }

    @Override
    public void awaitPermit(String operation) {
        long started = System.nanoTime();
        String token = UUID.randomUUID().toString();
        for (;;) {
            Long wait = redis.execute(ACQUIRE, List.of("dramaai:qps:" + operation), limits.get(operation), token);
            if (wait != null && wait == 0) {
                return;
            }
            if (wait == null || Duration.ofNanos(System.nanoTime() - started).plusMillis(wait).compareTo(maxWait) > 0) {
                throw new IllegalStateException("AI 请求限流，等待超时");
            }
            try {
                Thread.sleep(wait);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("AI 限流等待已中断", exception);
            }
        }
    }
}
