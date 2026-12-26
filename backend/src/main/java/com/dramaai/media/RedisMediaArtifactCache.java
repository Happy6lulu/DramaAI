package com.dramaai.media;

import com.dramaai.middleware.DistributedLock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(name = "dramaai.redis.enabled", havingValue = "true")
public class RedisMediaArtifactCache implements MediaArtifactCache {
    private static final Logger LOG = LoggerFactory.getLogger(RedisMediaArtifactCache.class);
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final MediaProperties settings;
    private final MediaStorageService storage;
    private final DistributedLock locks;
    private final Duration ttl;
    private final Duration lockTtl;
    private final Duration maxWait;
    private final String provider;
    private final int subtitleMaxChars;

    public RedisMediaArtifactCache(StringRedisTemplate redis, ObjectMapper json, MediaProperties settings,
                                   MediaStorageService storage, DistributedLock locks,
                                   @Value("${dramaai.redis.cache-ttl}") Duration ttl,
                                   @Value("${dramaai.redis.cache-lock-ttl}") Duration lockTtl,
                                   @Value("${dramaai.redis.cache-wait}") Duration maxWait,
                                   @Value("${dramaai.media.provider:mock}") String provider,
                                   @Value("${dramaai.media.subtitle-max-chars:16}") int subtitleMaxChars) {
        this.redis = redis;
        this.json = json;
        this.settings = settings;
        this.storage = storage;
        this.locks = locks;
        this.ttl = ttl;
        this.lockTtl = lockTtl;
        this.maxWait = maxWait;
        this.provider = provider;
        this.subtitleMaxChars = subtitleMaxChars;
    }

    @Override
    public Lookup getOrGenerate(String operation, String text, Supplier<Artifact> generate) {
        var media = settings.siliconflow();
        String hash = operation.equals("tts")
                ? contentHash(operation, provider, media.baseUrl(), text, media.ttsVoice(), media.ttsModel(),
                        Double.toString(media.ttsSpeed()), Integer.toString(media.ttsSampleRate()),
                        Integer.toString(subtitleMaxChars))
                : contentHash(operation, provider, media.baseUrl(), text, media.imageModel(), media.imageSize());
        String key = "dramaai:media:" + hash;
        long started = System.nanoTime();
        for (;;) {
            Artifact hit = read(key);
            if (hit != null) {
                return new Lookup(hit, true);
            }
            var lease = locks.acquire("content:" + hash, lockTtl);
            if (lease.isPresent()) {
                try (var ignored = lease.get()) {
                    hit = read(key);
                    if (hit != null) {
                        return new Lookup(hit, true);
                    }
                    Artifact artifact = generate.get();
                    if (!isMock(artifact.url())) {
                        String url = storage.preserveCachedArtifact(artifact.url(), hash);
                        artifact = new Artifact(url, artifact.durationMs(), artifact.taskId(), artifact.costMs(),
                                artifact.subtitles());
                    }
                    try {
                        redis.opsForValue().set(key, encode(artifact), ttl);
                    } catch (DataAccessException exception) {
                        LOG.warn("Media cache write failed ({})", exception.getClass().getSimpleName());
                    }
                    return new Lookup(artifact, false);
                }
            }
            if (System.nanoTime() - started >= maxWait.toNanos()) {
                throw new IllegalStateException("相同内容正在生成，等待超时");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("内容缓存等待已中断", exception);
            }
        }
    }

    private Artifact read(String key) {
        String value = redis.opsForValue().get(key);
        if (value == null) {
            return null;
        }
        try {
            Artifact artifact = json.readValue(value, Artifact.class);
            if (artifact != null && artifact.url() != null
                    && (isMock(artifact.url()) || storage.isAvailable(artifact.url()))) {
                return artifact;
            }
        } catch (JsonProcessingException ignored) {
            // A cache entry from an incompatible format can be regenerated.
        }
        return null;
    }

    private boolean isMock(String url) {
        return "mock".equals(provider) && url.startsWith("mock://");
    }

    private String encode(Artifact artifact) {
        try {
            return json.writeValueAsString(artifact);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法保存媒体缓存", exception);
        }
    }

    static String contentHash(String... fields) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String field : fields) {
                byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
