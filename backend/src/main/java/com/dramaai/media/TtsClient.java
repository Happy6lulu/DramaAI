package com.dramaai.media;

import java.util.List;

public interface TtsClient {
    AudioClip synthesize(ShotMediaContext shot, String narrationText);

    record AudioClip(String assetUrl, long durationMs, String externalTaskId, long costMs,
                     List<SubtitleBuilder.Cue> subtitles) {
        public AudioClip(String assetUrl, long durationMs, String externalTaskId, long costMs) {
            this(assetUrl, durationMs, externalTaskId, costMs, List.of());
        }
    }
}
