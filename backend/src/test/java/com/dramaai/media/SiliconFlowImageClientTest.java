package com.dramaai.media;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.dramaai.media.MediaTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class SiliconFlowImageClientTest {
    @TempDir Path directory;

    @Test
    void usesKolorsFieldsDownloadsBothResponseShapesAndKeepsBearerOutOfDownload() throws Exception {
        try (var local = new LocalApi()) {
            var calls = new AtomicInteger();
            var request = new AtomicReference<JsonNode>();
            var auth = new AtomicReference<String>();
            var downloadAuth = new AtomicReference<String>();
            var image = new BufferedImage(2, 3, BufferedImage.TYPE_INT_RGB);
            var png = new ByteArrayOutputStream();
            ImageIO.write(image, "png", png);
            local.server.createContext("/v1/images/generations", exchange -> {
                request.set(MAPPER.readTree(exchange.getRequestBody()));
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.getResponseHeaders().set("x-siliconcloud-trace-id", "image-task");
                String key = calls.getAndIncrement() == 0 ? "images" : "data";
                reply(exchange, 200, "{\"%s\":[{\"url\":\"%s/file\"}]}".formatted(key, local.origin));
            });
            local.server.createContext("/file", exchange -> {
                downloadAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                reply(exchange, 200, png.toByteArray());
            });
            var properties = properties(directory, local.origin + "/v1/");
            var storage = new MediaStorageService(properties);
            var client = new SiliconFlowImageClient(new SiliconFlowHttp(MAPPER, properties), properties, MAPPER, storage);

            var first = client.generate(SHOT, "style, character, original");
            var second = client.generate(new ShotMediaContext(2, 8, 2, 1), "style, character, original");
            assertEquals("Kwai-Kolors/Kolors", request.get().path("model").asText());
            assertEquals("720x1280", request.get().path("image_size").asText());
            assertFalse(request.get().has("size"));
            assertEquals("style, character, original", request.get().path("prompt").asText());
            assertEquals("Bearer " + TEST_KEY, auth.get());
            assertNull(downloadAuth.get());
            assertEquals("image-task", first.externalTaskId());
            assertEquals("/media/projects/2/shots/7/v3/image.png", first.assetUrl());
            assertEquals(3, ImageIO.read(storage.resolve(first.assetUrl()).toFile()).getHeight());
            assertTrue(Files.size(storage.resolve(second.assetUrl())) > 0);
        }
    }

    @Test
    void doesNotRetryBadRequestOrExposeKeyOrUpstreamBody() throws Exception {
        try (var local = new LocalApi()) {
            var calls = new AtomicInteger();
            local.server.createContext("/v1/images/generations", exchange -> {
                calls.incrementAndGet();
                exchange.getResponseHeaders().set("x-request-id", TEST_KEY);
                reply(exchange, 400, TEST_KEY);
            });
            var properties = properties(directory, local.origin + "/v1");
            var client = new SiliconFlowImageClient(new SiliconFlowHttp(MAPPER, properties), properties, MAPPER,
                    new MediaStorageService(properties));
            var error = assertThrows(MediaCallException.class, () -> client.generate(SHOT, "prompt"));
            assertTrue(error.getMessage().contains("HTTP 400"));
            assertFalse(error.getMessage().contains(TEST_KEY));
            assertFalse(error.getExternalTaskId().contains(TEST_KEY));
            assertEquals(1, calls.get());
        }
    }
}
