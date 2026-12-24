package com.dramaai.media;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

final class MediaTestSupport {
    static final ObjectMapper MAPPER = new ObjectMapper();
    static final String TEST_KEY = "offline-test-credential";
    static final ShotMediaContext SHOT = new ShotMediaContext(2, 7, 1, 3);

    private MediaTestSupport() {
    }

    static MediaProperties properties(Path path, String baseUrl) {
        return new MediaProperties(path, new MediaProperties.SiliconFlow(baseUrl, TEST_KEY, "Kwai-Kolors/Kolors",
                "720x1280", "FunAudioLLM/CosyVoice2-0.5B", "FunAudioLLM/CosyVoice2-0.5B:alex", 44100, 1.0, 5, 2),
                new MediaProperties.Video(720, 1280, 25, "libx264", "yuv420p", 12800, "aac", 44100, 2,
                        "128k", true, "Microsoft YaHei", System.getProperty("test.ffmpeg", "ffmpeg"),
                        System.getProperty("test.ffprobe", "ffprobe"), 60));
    }

    static void reply(HttpExchange exchange, int status, String body) throws IOException {
        reply(exchange, status, body.getBytes(StandardCharsets.UTF_8));
    }

    static void reply(HttpExchange exchange, int status, byte[] body) throws IOException {
        try (exchange) {
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    static final class LocalApi implements AutoCloseable {
        final HttpServer server;
        final String origin;

        LocalApi() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.start();
            origin = "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
