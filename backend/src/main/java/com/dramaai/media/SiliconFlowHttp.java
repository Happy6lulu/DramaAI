package com.dramaai.media;

import com.dramaai.middleware.AiRateLimiter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
@ConditionalOnProperty(name = "dramaai.media.provider", havingValue = "siliconflow")
class SiliconFlowHttp {
    private final ObjectMapper mapper;
    private final MediaProperties.SiliconFlow settings;
    private final HttpClient client;
    private final Duration timeout;
    private final String baseUrl;
    private AiRateLimiter limiter;

    @Autowired(required = false)
    void setRateLimiter(AiRateLimiter limiter) {
        this.limiter = limiter;
    }

    SiliconFlowHttp(ObjectMapper mapper, MediaProperties properties) {
        this.mapper = mapper;
        settings = properties.siliconflow();
        if (settings.apiKey().isBlank()) {
            throw new IllegalStateException("硅基流动媒体模式需要配置 API Key");
        }
        if (settings.timeoutSeconds() < 1 || settings.maxRetries() < 0) {
            throw new IllegalArgumentException("硅基流动请求超时和重试配置无效");
        }
        baseUrl = settings.baseUrl().replaceAll("/+$", "");
        timeout = Duration.ofSeconds(settings.timeoutSeconds());
        client = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    Response post(String endpoint, Map<String, Object> fields, String accept, String operation) {
        String taskId = "siliconflow-" + operation + "-" + UUID.randomUUID();
        try {
            HttpRequest request = HttpRequest.newBuilder(httpUri(baseUrl + endpoint))
                    .timeout(timeout).header("Authorization", "Bearer " + settings.apiKey())
                    .header("Content-Type", "application/json").header("Accept", accept)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(fields))).build();
            return send(request, operation, taskId);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new MediaCallException("硅基流动 " + operation + " 请求配置或数据无效", taskId);
        }
    }

    byte[] download(String url, String generationTaskId) {
        try {
            HttpRequest request = HttpRequest.newBuilder(httpUri(url)).timeout(timeout).GET().build();
            return send(request, "image-download", generationTaskId).body();
        } catch (IllegalArgumentException exception) {
            throw new MediaCallException("硅基流动返回了无效的图片链接", generationTaskId);
        }
    }

    private Response send(HttpRequest request, String operation, String taskId) {
        String requestId = taskId;
        for (int attempt = 0; ; attempt++) {
            if (limiter != null && request.method().equals("POST")) {
                try {
                    limiter.awaitPermit(operation);
                } catch (RuntimeException exception) {
                    throw new MediaCallException("硅基流动 " + operation + " 限流服务未授予配额", taskId);
                }
            }
            var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
            try {
                var response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
                if (request.method().equals("POST")) {
                    requestId = response.headers().firstValue("x-request-id")
                            .or(() -> response.headers().firstValue("x-siliconcloud-trace-id"))
                            .filter(id -> !id.isBlank() && id.length() <= 255 && !id.contains(settings.apiKey()))
                            .orElse(requestId);
                }
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    return new Response(response.body(), requestId);
                }
                if ((status == 429 || status >= 500 && status <= 599) && attempt < settings.maxRetries()) {
                    Thread.sleep(Duration.ofMillis(250L << Math.min(attempt, 5)));
                    continue;
                }
                String detail = switch (status) {
                    case 400 -> "请求参数无效";
                    case 401 -> "认证失败";
                    case 429 -> "请求频率受限";
                    default -> "请求失败";
                };
                throw new MediaCallException("硅基流动 %s HTTP %d，%s".formatted(operation, status, detail), requestId);
            } catch (ExecutionException | TimeoutException exception) {
                pending.cancel(true);
                throw new MediaCallException("硅基流动 " + operation + " 网络或读取超时", requestId);
            } catch (InterruptedException exception) {
                pending.cancel(true);
                Thread.currentThread().interrupt();
                throw new MediaCallException("硅基流动 " + operation + " 请求已中断", requestId);
            }
        }
    }

    private static URI httpUri(String value) {
        URI uri = URI.create(value);
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
            throw new IllegalArgumentException("Invalid HTTP URI");
        }
        return uri;
    }

    record Response(byte[] body, String taskId) {
    }
}
