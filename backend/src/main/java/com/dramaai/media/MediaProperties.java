package com.dramaai.media;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties("dramaai.media")
public record MediaProperties(Path storageDir, SiliconFlow siliconflow, Video video) {
    public record SiliconFlow(String baseUrl, String apiKey, String imageModel, String imageSize,
                              String ttsModel, String ttsVoice, int ttsSampleRate, double ttsSpeed,
                              int timeoutSeconds, int maxRetries) {
        @Override
        public String toString() {
            return "SiliconFlow media configuration";
        }
    }

    public record Video(int width, int height, int fps, String videoCodec, String pixelFormat, int videoTrackTimescale,
                        String audioCodec, int audioSampleRate, int audioChannels, String audioBitrate,
                        boolean burnSubtitles, String subtitleFont, String ffmpegPath, String ffprobePath,
                        int timeoutSeconds) {
    }
}
