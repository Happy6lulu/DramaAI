package com.dramaai.middleware;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisMiddlewareTest {
    @Test
    @SuppressWarnings("unchecked")
    void unlockUsesOriginalOwnerTokenAndDoesNotReleaseContendedLock() {
        var redis = mock(StringRedisTemplate.class);
        var values = (ValueOperations<String, String>) mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        Duration ttl = Duration.ofSeconds(30);
        when(values.setIfAbsent(eq("dramaai:lock:project:7"), anyString(), eq(ttl))).thenReturn(true, false);
        var locks = new RedisDistributedLock(redis);
        var lease = locks.acquire("project:7", ttl).orElseThrow();
        assertTrue(locks.acquire("project:7", ttl).isEmpty());
        lease.close();

        var tokens = ArgumentCaptor.forClass(String.class);
        verify(values, times(2)).setIfAbsent(eq("dramaai:lock:project:7"), tokens.capture(), eq(ttl));
        assertNotEquals(tokens.getAllValues().getFirst(), tokens.getAllValues().getLast());
        verify(redis).execute(RedisDistributedLock.RELEASE, List.of("dramaai:lock:project:7"), tokens.getAllValues().getFirst());
        String script = RedisDistributedLock.RELEASE.getScriptAsString();
        assertTrue(script.contains("if redis.call('GET', KEYS[1]) == ARGV[1] then\n    return redis.call('DEL', KEYS[1])"));
    }

    @Test
    void slidingWindowScopesOperationsAndWaitsOrRejectsAccordingToBudget() {
        var redis = mock(StringRedisTemplate.class);
        when(redis.execute(eq(RedisAiRateLimiter.ACQUIRE), eq(List.of("dramaai:qps:image")), eq("2"), anyString()))
                .thenReturn(1L, 0L, 1000L);
        new RedisAiRateLimiter(redis, 1, 2, 3, Duration.ofSeconds(1)).awaitPermit("image");
        var noWait = new RedisAiRateLimiter(redis, 1, 2, 3, Duration.ZERO);
        assertThrows(IllegalStateException.class, () -> noWait.awaitPermit("image"));
        var tokens = ArgumentCaptor.forClass(String.class);
        verify(redis, times(3)).execute(eq(RedisAiRateLimiter.ACQUIRE), eq(List.of("dramaai:qps:image")), eq("2"), tokens.capture());
        assertEquals(tokens.getAllValues().get(0), tokens.getAllValues().get(1));
        String script = RedisAiRateLimiter.ACQUIRE.getScriptAsString();
        assertTrue(script.contains("redis.call('TIME')"));
        assertTrue(script.contains("now - 1000000"));
        assertTrue(script.contains("redis.call('ZCARD', KEYS[1]) < tonumber(ARGV[1])"));
    }
}
