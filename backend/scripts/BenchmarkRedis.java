import com.dramaai.media.MediaArtifactCache;
import com.dramaai.media.MediaProperties;
import com.dramaai.media.MediaStorageService;
import com.dramaai.media.RedisMediaArtifactCache;
import com.dramaai.middleware.RedisAiRateLimiter;
import com.dramaai.middleware.RedisDistributedLock;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// Manual probe. Put the packaged BOOT-INF/classes and BOOT-INF/lib/* on the Java classpath.
class BenchmarkRedis {
    record Permit(boolean allowed, double elapsedMs, String error) {}

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        int db = Integer.parseInt(args[1]);
        Path output = Path.of(args[2]);
        var server = new RedisStandaloneConfiguration("127.0.0.1", port);
        server.setDatabase(db);
        var factory = new LettuceConnectionFactory(server);
        factory.afterPropertiesSet();
        try {
            try (var connection = factory.getConnection()) {
                check(connection.serverCommands().dbSize() == 0, "Use a dedicated empty Redis DB");
                var version = connection.serverCommands().info("server").getProperty("redis_version");
                var template = new StringRedisTemplate(factory);
                var config = new Config();
                config.useSingleServer().setAddress("redis://127.0.0.1:" + port).setDatabase(db);
                RedissonClient redisson = Redisson.create(config);
                try {
                    var mapper = new ObjectMapper();
                    var results = Map.of("redisDb", db, "redisVersion", version,
                            "cache", cache(template, redisson, mapper, output.getParent()),
                            "limiter", limiter(template));
                    mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), results);
                } finally {
                    redisson.shutdown();
                }
            }
        } finally {
            factory.destroy();
        }
    }

    private static Map<String, Object> cache(StringRedisTemplate redis, RedissonClient client, ObjectMapper mapper,
                                            Path storage) throws Exception {
        var media = new MediaProperties(storage.resolve("media"), new MediaProperties.SiliconFlow(
                "http://127.0.0.1:1/v1", "", "Kwai-Kolors/Kolors", "720x1280", "FunAudioLLM/CosyVoice2-0.5B",
                "FunAudioLLM/CosyVoice2-0.5B:alex", 44100, 1.0, 60, 2), null);
        var cache = new RedisMediaArtifactCache(redis, mapper, media, new MediaStorageService(media),
                new RedisDistributedLock(client), Duration.ofDays(7), Duration.ofSeconds(60), "mock", 16);
        String content = "benchmark-" + UUID.randomUUID();
        var calls = new AtomicInteger();
        var results = burst(10, () -> cache.getOrGenerate("tts", content, () -> {
            calls.incrementAndGet();
            try {
                Thread.sleep(400);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
            return new MediaArtifactCache.Artifact("mock://tts/" + content, 1000, "mock-tts", 400, List.of());
        }));
        var keys = redis.keys("dramaai:media:*"); // Only this probe's dedicated DB is queried.
        long hits = results.stream().filter(MediaArtifactCache.Lookup::reused).count();
        long urls = results.stream().map(result -> result.artifact().url()).distinct().count();
        check(calls.get() == 1 && hits == 9 && urls == 1 && keys.size() == 1, "Cache burst failed");
        redis.delete(keys);
        return Map.of("requests", results.size(), "mockCalls", calls.get(), "hits", hits, "distinctUrls", urls,
                "key", keys.iterator().next(), "perRequestReused", results.stream().map(MediaArtifactCache.Lookup::reused).toList());
    }

    private static List<Map<String, Object>> limiter(StringRedisTemplate redis) throws Exception {
        int qps = 2;
        var results = new ArrayList<Map<String, Object>>();
        for (String operation : List.of("llm", "tts", "image")) {
            var limiter = new RedisAiRateLimiter(redis, qps, qps, qps, Duration.ZERO);
            long start = System.nanoTime();
            var attempts = burst(4, () -> permit(limiter, operation));
            double burstMs = elapsedMs(start);
            long allowed = attempts.stream().filter(Permit::allowed).count();
            check(allowed == qps && burstMs < 1000, "Expected exactly two permits within one window");
            Thread.sleep(1100);
            var recovered = permit(limiter, operation);
            check(recovered.allowed(), "Next window did not recover");
            results.add(Map.of("operation", operation, "qps", qps, "windowMs", 1000, "maxWaitMs", 0,
                    "requests", attempts, "burstMs", burstMs, "allowed", allowed, "blocked", attempts.size() - allowed,
                    "recoveryWaitMs", 1100, "recovery", recovered));
        }
        Thread.sleep(1100);
        var limiter = new RedisAiRateLimiter(redis, qps, qps, qps, Duration.ofSeconds(5));
        var queued = burst(4, () -> permit(limiter, "image"));
        check(queued.stream().allMatch(Permit::allowed), "Default wait should permit the second batch");
        results.add(Map.of("operation", "image", "qps", qps, "windowMs", 1000, "maxWaitMs", 5000,
                "requests", queued, "allowed", queued.size(), "blocked", 0));
        return results;
    }

    private static Permit permit(RedisAiRateLimiter limiter, String operation) {
        long start = System.nanoTime();
        try {
            limiter.awaitPermit(operation);
            return new Permit(true, elapsedMs(start), "");
        } catch (IllegalStateException failure) {
            check("AI 请求限流，等待超时".equals(failure.getMessage()), "Unexpected failure: " + failure);
            return new Permit(false, elapsedMs(start), failure.getMessage());
        }
    }

    private static <T> List<T> burst(int total, Callable<T> operation) throws Exception {
        var gate = new CyclicBarrier(total);
        try (var workers = Executors.newFixedThreadPool(total)) {
            var pending = new ArrayList<java.util.concurrent.Future<T>>();
            for (int index = 0; index < total; index++) {
                pending.add(workers.submit(() -> {
                    gate.await(5, TimeUnit.SECONDS);
                    return operation.call();
                }));
            }
            var results = new ArrayList<T>();
            for (var future : pending) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    private static double elapsedMs(long start) {
        return (System.nanoTime() - start) / 1_000_000.0;
    }
}
