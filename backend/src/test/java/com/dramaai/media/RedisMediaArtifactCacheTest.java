package com.dramaai.media;

import com.dramaai.middleware.DistributedLock;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RedisMediaArtifactCacheTest {
    @Test
    void hashIsDeterministicAndSeparatesFieldBoundariesAndSettings() {
        String hash = RedisMediaArtifactCache.contentHash("tts", "一句话", "voice", "model", "1.0");
        assertEquals(64, hash.length());
        assertEquals(hash, RedisMediaArtifactCache.contentHash("tts", "一句话", "voice", "model", "1.0"));
        assertNotEquals(hash, RedisMediaArtifactCache.contentHash("tts", "一句话", "voice", "model", "1.1"));
        assertNotEquals(RedisMediaArtifactCache.contentHash("ab", "c"), RedisMediaArtifactCache.contentHash("a", "bc"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void usesExistingFileAndRegeneratesMissingFile() throws Exception {
        var redis = mock(StringRedisTemplate.class);
        var values = (ValueOperations<String, String>) mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var settings = mock(MediaProperties.class);
        var storage = mock(MediaStorageService.class);
        var locks = mock(DistributedLock.class);
        var json = new ObjectMapper();
        when(settings.siliconflow()).thenReturn(new MediaProperties.SiliconFlow("https://example.test", "",
                "image", "720x1280", "model", "voice", 44100, 1.0, 60, 0));
        when(locks.acquire(startsWith("content:"), eq(Duration.ofMinutes(10)))).thenReturn(Optional.of(() -> {}));
        var old = new MediaArtifactCache.Artifact("/media/old.png", 0, "old", 1, List.of());
        var fresh = new MediaArtifactCache.Artifact("/media/fresh.png", 0, "fresh", 1, List.of());
        when(values.get(startsWith("dramaai:media:"))).thenReturn(json.writeValueAsString(old));
        when(storage.isAvailable(old.url())).thenReturn(true, false);
        when(storage.preserveCachedArtifact(eq(fresh.url()), anyString())).thenReturn("/media/cache/image.png");
        var cache = new RedisMediaArtifactCache(redis, json, settings, storage, locks, Duration.ofDays(7),
                Duration.ofMinutes(10), Duration.ZERO, "siliconflow", 16);

        assertEquals(new MediaArtifactCache.Lookup(old, true), cache.getOrGenerate("image", "完整提示", () -> {
            fail("cache hit must skip external request");
            return null;
        }));
        var lookup = cache.getOrGenerate("image", "完整提示", () -> fresh);
        assertFalse(lookup.reused());
        assertEquals("/media/cache/image.png", lookup.artifact().url());
        verify(values).set(startsWith("dramaai:media:"), contains("cache/image.png"), eq(Duration.ofDays(7)));
    }
}
