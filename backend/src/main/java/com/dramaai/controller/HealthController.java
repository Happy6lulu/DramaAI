package com.dramaai.controller;

import com.dramaai.dto.Result;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class HealthController {
    @Value("${dramaai.llm.provider:mock}")
    private String llmProvider;
    @Value("${dramaai.media.provider:mock}")
    private String mediaProvider;
    @Value("${dramaai.async.enabled:false}")
    private boolean asyncEnabled;
    @Value("${dramaai.redis.enabled:false}")
    private boolean redisEnabled;

    @GetMapping("/health")
    public Result<Map<String, String>> health() {
        return Result.success(Map.of("status", "UP", "llm_provider", llmProvider, "media_provider", mediaProvider,
                "async_enabled", Boolean.toString(asyncEnabled), "redis_enabled", Boolean.toString(redisEnabled)));
    }
}
