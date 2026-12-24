package com.dramaai.media;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "dramaai.media.provider", havingValue = "siliconflow")
public class SiliconFlowTtsClient implements TtsClient {
    private final SiliconFlowHttp http;
    private final MediaProperties.SiliconFlow settings;
    private final MediaStorageService storage;
    private final MediaProbeService probe;
    private final SubtitleBuilder subtitles;

    SiliconFlowTtsClient(SiliconFlowHttp http, MediaProperties properties, MediaStorageService storage,
                         MediaProbeService probe, SubtitleBuilder subtitles) {
        this.http = http;
        settings = properties.siliconflow();
        this.storage = storage;
        this.probe = probe;
        this.subtitles = subtitles;
    }

    @Override
    public AudioClip synthesize(ShotMediaContext shot, String narrationText) {
        long started = System.nanoTime();
        var response = http.post("/audio/speech", Map.of("model", settings.ttsModel(), "input", narrationText,
                "voice", settings.ttsVoice(), "response_format", "mp3", "sample_rate", settings.ttsSampleRate(),
                "speed", settings.ttsSpeed(), "stream", false), "audio/mpeg", "tts");
        try {
            var audio = storage.shotFile(shot, "audio.mp3");
            var temporary = storage.temporarySibling(audio, ".mp3");
            try {
                if (response.body().length == 0) {
                    throw new MediaCallException("硅基流动返回了空音频", response.taskId());
                }
                Files.write(temporary, response.body());
                var result = probe.probe(temporary, response.taskId());
                if (result.audio() == null || !"mp3".equals(result.audio().codec())) {
                    throw new MediaCallException("硅基流动响应不包含 MP3 音频流", response.taskId());
                }
                var cues = subtitles.build(narrationText, result.durationMs());
                if (!cues.isEmpty()) {
                    storage.save(storage.shotFile(shot, "shot.srt"), subtitles.toSrt(cues).getBytes(StandardCharsets.UTF_8));
                }
                storage.publish(temporary, audio);
                return new AudioClip(storage.url(audio), result.durationMs(), response.taskId(),
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), cues);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException | IllegalArgumentException exception) {
            throw new MediaCallException("硅基流动音频或字幕本地保存失败", response.taskId());
        }
    }
}
