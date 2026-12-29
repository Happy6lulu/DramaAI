package com.dramaai.middleware;

import com.dramaai.DramaAiApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.redisson.api.RedissonClient;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.data.redis.RedisConnectionDetails;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RedissonLockConfigurationTest {
    @Test
    void offlineApplicationStartsWithRedisUnavailable() {
        try (var app = start(false, 1)) {
            assertTrue(app.getBeansOfType(RedissonClient.class).isEmpty());
            assertTrue(app.getBeansOfType(DistributedLock.class).isEmpty());
            assertInstanceOf(LettuceConnectionFactory.class, app.getBean(RedisConnectionFactory.class));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "test.redisson.watchdog", matches = "true")
    void watchdogKeepsOtherClientOutBeyondTwoTimeouts() throws Exception {
        int port = Integer.getInteger("test.redisson.port", 6379);
        try (var app = start(true, port)) {
            var redisson = app.getBean(RedissonClient.class);
            assertEquals(3000, redisson.getConfig().getLockWatchdogTimeout());
            assertInstanceOf(LettuceConnectionFactory.class, app.getBean(RedisConnectionFactory.class));
            var owner = app.getBean(DistributedLock.class);
            var competitor = new RedissonLockConfiguration().redissonClient(app.getBean(RedisConnectionDetails.class),
                    app.getBean(RedisProperties.class), Duration.ofSeconds(3));
            try {
                var other = new RedisDistributedLock(competitor);
                String key = "watchdog-test:" + UUID.randomUUID();
                try (var lease = owner.acquire(key, Duration.ZERO).orElseThrow()) {
                    for (int poll = 0; poll < 14; poll++) {
                        Thread.sleep(500);
                        assertTrue(other.acquire(key, Duration.ZERO).isEmpty(), "Lock expired while owned");
                    }
                    assertTrue(redisson.getLock("dramaai:lock:" + key).isHeldByCurrentThread());
                }
                try (var lease = other.acquire(key, Duration.ofSeconds(1)).orElseThrow()) {
                    assertTrue(competitor.getLock("dramaai:lock:" + key).isHeldByCurrentThread());
                }
            } finally {
                competitor.shutdown();
            }
        }
    }

    private static ConfigurableApplicationContext start(boolean redis, int port) {
        return new SpringApplicationBuilder(DramaAiApplication.class).web(WebApplicationType.NONE).run(
                "--spring.config.location=classpath:/application.yml",
                "--spring.profiles.active=redisson-lock-test",
                "--spring.data.redis.url=redis://127.0.0.1:" + port + "/0",
                "--dramaai.redis.enabled=" + redis,
                "--dramaai.redis.lock-watchdog-timeout=3s",
                "--dramaai.async.enabled=false", "--dramaai.llm.provider=mock", "--dramaai.media.provider=mock");
    }
}
