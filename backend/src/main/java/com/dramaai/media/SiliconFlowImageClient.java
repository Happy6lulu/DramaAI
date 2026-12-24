package com.dramaai.media;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "dramaai.media.provider", havingValue = "siliconflow")
public class SiliconFlowImageClient implements ImageClient {
    private final SiliconFlowHttp http;
    private final MediaProperties.SiliconFlow settings;
    private final ObjectMapper mapper;
    private final MediaStorageService storage;

    SiliconFlowImageClient(SiliconFlowHttp http, MediaProperties properties, ObjectMapper mapper, MediaStorageService storage) {
        this.http = http;
        settings = properties.siliconflow();
        this.mapper = mapper;
        this.storage = storage;
    }

    @Override
    public ImageAsset generate(ShotMediaContext shot, String anchoredPrompt) {
        long started = System.nanoTime();
        var response = http.post("/images/generations", Map.of("model", settings.imageModel(),
                "prompt", anchoredPrompt, "image_size", settings.imageSize()), "application/json", "image");
        try {
            var json = mapper.readTree(response.body());
            String source = json == null ? "" : json.path("images").path(0).path("url").asText("");
            if (source.isBlank() && json != null) {
                source = json.path("data").path(0).path("url").asText("");
            }
            if (source.isBlank()) {
                throw new MediaCallException("硅基流动生图响应缺少图片 URL", response.taskId());
            }
            byte[] downloaded = http.download(source, response.taskId());
            var image = ImageIO.read(new ByteArrayInputStream(downloaded));
            var png = new ByteArrayOutputStream();
            if (image == null || !ImageIO.write(image, "png", png)) {
                throw new MediaCallException("硅基流动返回的图片无法解码", response.taskId());
            }
            var file = storage.shotFile(shot, "image.png");
            storage.save(file, png.toByteArray());
            return new ImageAsset(storage.url(file), response.taskId(),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        } catch (IOException | IllegalArgumentException exception) {
            throw new MediaCallException("硅基流动图片响应解析或本地保存失败", response.taskId());
        }
    }
}
