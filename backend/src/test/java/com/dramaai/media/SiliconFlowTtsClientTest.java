package com.dramaai.media;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.dramaai.media.MediaTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SiliconFlowTtsClientTest {
    @TempDir Path directory;

    @Test
    void sendsCosyVoiceFieldsRetries429And5xxThenSavesProbedAudioAndSubtitles() throws Exception {
        try (var local = new LocalApi()) {
            var attempts = new CopyOnWriteArrayList<Long>();
            var request = new AtomicReference<JsonNode>();
            byte[] bytes = {1, 2, 3};
            local.server.createContext("/v1/audio/speech", exchange -> {
                attempts.add(System.nanoTime());
                request.set(MAPPER.readTree(exchange.getRequestBody()));
                int status = switch (attempts.size()) {
                    case 1 -> 429;
                    case 2 -> 503;
                    default -> 200;
                };
                exchange.getResponseHeaders().set("x-request-id", "speech-" + attempts.size());
                reply(exchange, status, bytes);
            });
            var properties = properties(directory, local.origin + "/v1");
            var storage = new MediaStorageService(properties);
            var probe = mock(MediaProbeService.class);
            when(probe.probe(any(), any())).thenAnswer(call -> {
                assertArrayEquals(bytes, Files.readAllBytes(call.getArgument(0)));
                assertEquals("speech-3", call.getArgument(1));
                return new MediaProbeService.ProbeResult(1597, null, new MediaProbeService.AudioStream("mp3", 44100, 1, "mono"), 0);
            });
            var client = new SiliconFlowTtsClient(new SiliconFlowHttp(MAPPER, properties), properties, storage,
                    probe, new SubtitleBuilder(16));
            var result = client.synthesize(SHOT, "穿过长街，再往前走。");

            assertEquals("FunAudioLLM/CosyVoice2-0.5B", request.get().path("model").asText());
            assertEquals("FunAudioLLM/CosyVoice2-0.5B:alex", request.get().path("voice").asText());
            assertEquals("穿过长街，再往前走。", request.get().path("input").asText());
            assertEquals("mp3", request.get().path("response_format").asText());
            assertEquals(44100, request.get().path("sample_rate").asInt());
            assertEquals(1.0, request.get().path("speed").asDouble());
            assertEquals(3, attempts.size());
            assertTrue(delay(attempts, 0) >= 240);
            assertTrue(delay(attempts, 1) >= 490);
            assertEquals("speech-3", result.externalTaskId());
            assertTrue(result.costMs() >= 750);
            assertEquals(1597, result.durationMs());
            assertEquals(1597, result.subtitles().getLast().endMs());
            assertArrayEquals(bytes, Files.readAllBytes(storage.resolve(result.assetUrl())));
            assertTrue(Files.readString(storage.shotFile(SHOT, "shot.srt")).contains("00:00:01,597"));
        }
    }

    @Test
    void doesNotRetryUnauthorizedOrLeakKey() throws Exception {
        try (var local = new LocalApi()) {
            var attempts = new AtomicInteger();
            local.server.createContext("/v1/audio/speech", exchange -> {
                attempts.incrementAndGet();
                reply(exchange, 401, TEST_KEY);
            });
            var properties = properties(directory, local.origin + "/v1");
            var probe = mock(MediaProbeService.class);
            var client = new SiliconFlowTtsClient(new SiliconFlowHttp(MAPPER, properties), properties,
                    new MediaStorageService(properties), probe, new SubtitleBuilder(16));
            var error = assertThrows(MediaCallException.class, () -> client.synthesize(SHOT, "旁白"));
            assertTrue(error.getMessage().contains("HTTP 401"));
            assertFalse(error.getMessage().contains(TEST_KEY));
            assertTrue(error.getExternalTaskId().startsWith("siliconflow-tts-"));
            assertEquals(1, attempts.get());
            verifyNoInteractions(probe);
        }
    }

    private static long delay(List<Long> calls, int index) {
        return TimeUnit.NANOSECONDS.toMillis(calls.get(index + 1) - calls.get(index));
    }
}
