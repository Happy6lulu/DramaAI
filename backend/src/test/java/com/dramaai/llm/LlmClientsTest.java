package com.dramaai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LlmClientsTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final StoryboardProperties settings = new StoryboardProperties(1, 8, 1, 300, 2, false);

    @Test
    void mockIsDeterministicAndShortTextUsesOneShot() {
        var client = new MockLlmClient(mapper, settings,
                new LlmProperties(new LlmProperties.Mock(LlmProperties.MockFault.NONE), null),
                new ShotFallback(settings));
        String raw = client.splitToShots("雨停了。", "", "");
        assertEquals(raw, client.splitToShots("雨停了。", "", ""));
        var result = new JsonShotParser(mapper).parseStoryboard(raw);
        assertEquals(1, result.size());
        assertEquals("雨停了。", result.getFirst().narrationText());
    }

    @Test
    void fallbackCutsAtPunctuationAndSuppliesMissingPromptAndMotion() {
        var shot = new ShotDraftDTO(2, "她握住古玉。" + "溢".repeat(300), "", "unknown");
        var result = new ShotFallback(settings).apply(shot);
        assertEquals("她握住古玉。", result.narrationText());
        assertEquals("zoom_in", result.cameraMotion());
        assertTrue(new ShotValidator(settings).validateShot(result).isEmpty());
    }

    @Test
    void openAiClientUsesChatCompletionsAndSanitizesProviderErrors() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<JsonNode> request = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicInteger status = new AtomicInteger(200);
        String output = "[{\"shot_index\":1}]";
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                request.set(mapper.readTree(exchange.getRequestBody()));
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] response = mapper.writeValueAsBytes(status.get() == 200
                        ? Map.of("choices", List.of(Map.of("message", Map.of("content", output))))
                        : Map.of("error", "provider-internal diagnostic"));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status.get(), response.length);
                exchange.getResponseBody().write(response);
            }
        });

        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/";
            var properties = new LlmProperties(null, new LlmProperties.OpenAi(
                    base, "test-placeholder", "local-test", Duration.ofSeconds(2), Duration.ofSeconds(3)));
            var client = new OpenAiCompatibleLlmClient(RestClient.builder(), properties, settings, mapper);

            assertEquals(output, client.splitToShots("小说", "画风", "主角"));
            assertEquals("Bearer test-placeholder", authorization.get());
            assertEquals("local-test", request.get().path("model").asText());
            JsonNode userMessage = request.get().path("messages").path(1).path("content");
            assertTrue(userMessage.isTextual());
            assertEquals("小说", mapper.readTree(userMessage.textValue()).path("novel_text").asText());

            status.set(429);
            var error = assertThrows(LlmCallException.class, () -> client.splitToShots("小说", "画风", "主角"));
            assertTrue(error.getMessage().contains("429"));
            assertFalse(error.getMessage().contains("provider-internal"));
        } finally {
            server.stop(0);
        }
    }
}
