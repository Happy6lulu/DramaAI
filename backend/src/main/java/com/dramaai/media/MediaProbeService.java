package com.dramaai.media;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

@Component
public class MediaProbeService {
    private final MediaProcessRunner processes;
    private final ObjectMapper mapper;
    private final MediaProperties.Video settings;

    MediaProbeService(MediaProcessRunner processes, ObjectMapper mapper, MediaProperties properties) {
        this.processes = processes;
        this.mapper = mapper;
        settings = properties.video();
    }

    public ProbeResult probe(Path file, String taskId) {
        String output = processes.run(List.of(MediaProcessRunner.executable(settings.ffprobePath()), "-v", "error",
                "-show_entries", "format=duration:stream=codec_type,codec_name,width,height,pix_fmt,r_frame_rate,"
                        + "time_base,duration_ts,sample_rate,channels,channel_layout", "-of", "json", file.toAbsolutePath().toString()),
                null, Duration.ofSeconds(settings.timeoutSeconds()), "ffprobe", taskId);
        try {
            JsonNode root = mapper.readTree(output);
            if (root == null || !root.isObject()) {
                throw new MediaCallException("ffprobe 返回的媒体信息无效", taskId);
            }
            long duration = new BigDecimal(root.path("format").path("duration").asText())
                    .movePointRight(3).setScale(0, RoundingMode.HALF_UP).longValueExact();
            VideoStream video = null;
            AudioStream audio = null;
            long videoDurationTicks = 0;
            for (JsonNode stream : root.path("streams")) {
                String codec = stream.path("codec_name").asText();
                String type = stream.path("codec_type").asText();
                if (video == null && "video".equals(type)) {
                    video = new VideoStream(codec, stream.path("width").asInt(), stream.path("height").asInt(),
                            stream.path("pix_fmt").asText(), stream.path("r_frame_rate").asText(),
                            stream.path("time_base").asText());
                    videoDurationTicks = stream.path("duration_ts").asLong();
                } else if (audio == null && "audio".equals(type)) {
                    audio = new AudioStream(codec, stream.path("sample_rate").asInt(), stream.path("channels").asInt(),
                            stream.path("channel_layout").asText());
                }
            }
            if (duration <= 0 || video == null && audio == null) {
                throw new MediaCallException("ffprobe 未检测到有效媒体流或时长", taskId);
            }
            return new ProbeResult(duration, video, audio, videoDurationTicks);
        } catch (JsonProcessingException | IllegalArgumentException | ArithmeticException exception) {
            throw new MediaCallException("ffprobe 返回的媒体信息无效", taskId);
        }
    }

    public record ProbeResult(long durationMs, VideoStream video, AudioStream audio, long videoDurationTicks) {
    }

    public record VideoStream(String codec, int width, int height, String pixelFormat, String fps, String timeBase) {
    }

    public record AudioStream(String codec, int sampleRate, int channels, String channelLayout) {
    }
}
