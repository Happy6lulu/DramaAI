package com.dramaai.llm;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("dramaai.llm")
public record LlmProperties(Mock mock, OpenAi openai) {
    public record Mock(MockFault fault) {
    }

    public enum MockFault {
        NONE, WRAPPED_JSON, REPAIRABLE, UNREPAIRABLE
    }

    public record OpenAi(String baseUrl, String apiKey, String model,
                         Duration connectTimeout, Duration readTimeout) {
    }
}
