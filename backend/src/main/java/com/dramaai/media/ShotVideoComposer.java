package com.dramaai.media;

import java.util.List;

public interface ShotVideoComposer {
    ShotRenderResult renderShot(ShotRenderRequest request);

    ConcatResult concatShots(List<String> shotVideoUrls, Long projectId);

    default boolean canReuse(String url) {
        return url != null;
    }

    record ShotRenderRequest(ShotMediaContext shot, String audioUrl, long audioDurationMs,
                             String imageUrl, String cameraMotion) {
    }

    record ShotRenderResult(String videoUrl, String externalTaskId, long costMs) {
    }

    record ConcatResult(String finalVideoUrl, long totalDurationMs, String externalTaskId, long costMs) {
    }
}
