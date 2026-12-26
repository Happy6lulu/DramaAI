package com.dramaai.media;

import java.util.List;
import java.util.function.Supplier;

public interface MediaArtifactCache {
    Lookup getOrGenerate(String operation, String text, Supplier<Artifact> generate);

    record Artifact(String url, long durationMs, String taskId, long costMs, List<SubtitleBuilder.Cue> subtitles) {
    }

    record Lookup(Artifact artifact, boolean reused) {
    }
}
