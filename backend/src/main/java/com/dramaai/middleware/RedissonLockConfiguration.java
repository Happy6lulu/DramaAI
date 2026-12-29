package com.dramaai.middleware;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.data.redis.RedisConnectionDetails;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "dramaai.redis.enabled", havingValue = "true")
class RedissonLockConfiguration {
    @Bean(destroyMethod = "shutdown")
    RedissonClient redissonClient(RedisConnectionDetails details, RedisProperties properties,
                                  @Value("${dramaai.redis.lock-watchdog-timeout:30s}") Duration watchdog)
            throws URISyntaxException {
        if (watchdog.toMillis() <= 0) {
            throw new IllegalArgumentException("Redis lock watchdog timeout must be positive");
        }
        var standalone = details.getStandalone();
        var ssl = standalone.getSslBundle();
        var protocol = ssl != null || properties.getSsl().isEnabled() ? "rediss" : "redis";
        var address = new URI(protocol, null, standalone.getHost(), standalone.getPort(), null, null, null);
        var config = new Config().setLockWatchdogTimeout(watchdog.toMillis());
        var server = config.useSingleServer().setAddress(address.toString()).setDatabase(standalone.getDatabase())
                .setUsername(details.getUsername()).setPassword(details.getPassword())
                .setClientName(properties.getClientName());
        if (ssl != null) {
            var managers = ssl.getManagers();
            server.setSslTrustManagerFactory(managers.getTrustManagerFactory())
                    .setSslKeyManagerFactory(managers.getKeyManagerFactory());
        }
        if (properties.getConnectTimeout() != null) {
            server.setConnectTimeout(Math.toIntExact(properties.getConnectTimeout().toMillis()));
        }
        if (properties.getTimeout() != null) {
            server.setTimeout(Math.toIntExact(properties.getTimeout().toMillis()));
        }
        return Redisson.create(config);
    }
}
