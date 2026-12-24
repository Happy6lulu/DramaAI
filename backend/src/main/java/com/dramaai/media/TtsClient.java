package com.dramaai.media;

import java.nio.file.Path;

public interface TtsClient {
    AudioClip synthesize(String narrationText);

    record AudioClip(Path file, long durationMs) {
    }
}
