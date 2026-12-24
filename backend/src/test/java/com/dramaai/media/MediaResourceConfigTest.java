package com.dramaai.media;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static com.dramaai.media.MediaTestSupport.SHOT;
import static com.dramaai.media.MediaTestSupport.properties;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MediaResourceConfigTest {
    @TempDir Path directory;

    @Test
    void servesTypedFilesAndRangeRequestsAndRejectsTraversal() throws Exception {
        var storage = new MediaStorageService(properties(directory.resolve("test data"), ""));
        byte[] bytes = {11, 22, 33, 44};
        for (String name : new String[]{"audio.mp3", "image.png", "shot.mp4"}) {
            storage.save(storage.shotFile(SHOT, name), bytes);
        }
        Files.write(directory.resolve("outside.mp4"), bytes);
        try (var context = new SpringApplicationBuilder(TestWebApp.class)
                .initializers(app -> app.getBeanFactory().registerSingleton("mediaStorageService", storage))
                .run("--server.port=0", "--server.address=127.0.0.1", "--spring.config.name=media-resource-test",
                        "--spring.main.banner-mode=off", "--logging.level.root=ERROR")) {
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            String origin = "http://127.0.0.1:" + port;
            try (HttpClient http = HttpClient.newHttpClient()) {
                for (var entry : Map.of("audio.mp3", "audio/mpeg", "image.png", "image/png", "shot.mp4", "video/mp4").entrySet()) {
                    String url = storage.url(storage.shotFile(SHOT, entry.getKey()));
                    var response = http.send(HttpRequest.newBuilder(URI.create(origin + url)).header("Range", "bytes=1-2").build(),
                            HttpResponse.BodyHandlers.ofByteArray());
                    assertEquals(206, response.statusCode());
                    assertEquals(entry.getValue(), response.headers().firstValue("Content-Type").orElseThrow());
                    assertArrayEquals(new byte[]{22, 33}, response.body());
                }
                var blocked = http.send(HttpRequest.newBuilder(URI.create(origin + "/media/%2e%2e/outside.mp4")).build(),
                        HttpResponse.BodyHandlers.discarding());
                assertEquals(404, blocked.statusCode());
            }
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = DataSourceAutoConfiguration.class)
    @Import(MediaResourceConfig.class)
    static class TestWebApp {
    }
}
