package com.dramaai.middleware;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisMiddlewareTest {
    @Test
    void usesWatchdogAndReleasesOnTheAcquiringThread() throws Exception {
        var redisson = mock(RedissonClient.class);
        var lock = mock(RLock.class);
        when(redisson.getLock("dramaai:lock:project:7")).thenReturn(lock);
        when(lock.tryLock(0, TimeUnit.MILLISECONDS)).thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);

        var lease = new RedisDistributedLock(redisson).acquire("project:7", Duration.ZERO).orElseThrow();
        Thread.startVirtualThread(lease::close).join();
        verify(lock).tryLock(0, TimeUnit.MILLISECONDS);
        verifyNoMoreInteractions(lock);
        lease.close();
        lease.close();
        verify(lock).isHeldByCurrentThread();
        verify(lock).unlock();
    }

    @Test
    void contendedOrExpiredLockIsNeverUnlocked() throws Exception {
        var redisson = mock(RedissonClient.class);
        var lock = mock(RLock.class);
        when(redisson.getLock("dramaai:lock:shot:9")).thenReturn(lock);
        when(lock.tryLock(125, TimeUnit.MILLISECONDS)).thenReturn(false, true);
        var locks = new RedisDistributedLock(redisson);
        var wait = Duration.ofMillis(125);
        assertTrue(locks.acquire("shot:9", wait).isEmpty());
        verify(lock, never()).isHeldByCurrentThread();
        locks.acquire("shot:9", wait).orElseThrow().close();
        verify(lock).isHeldByCurrentThread();
        verify(lock, never()).unlock();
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
