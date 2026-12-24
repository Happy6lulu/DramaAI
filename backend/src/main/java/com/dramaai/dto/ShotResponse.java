package com.dramaai.dto;

import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ShotStatus;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;

public record ShotResponse(
        String id,
        String projectId,
        int shotIndex,
        String narrationText,
        String imagePrompt,
        String cameraMotion,
        String audioUrl,
        Long audioDurationMs,
        JsonNode subtitleJson,
        String imageUrl,
        String videoUrl,
        int version,
        ShotStatus status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public static ShotResponse from(StoryShot shot) {
        return new ShotResponse(shot.getId().toString(), shot.getProjectId().toString(), shot.getShotIndex(),
                shot.getNarrationText(), shot.getImagePrompt(), shot.getCameraMotion(), shot.getAudioUrl(),
                shot.getAudioDurationMs(), shot.getSubtitleJson(), shot.getImageUrl(), shot.getVideoUrl(),
                shot.getVersion(), shot.getStatus(), shot.getCreatedAt(), shot.getUpdatedAt());
    }
}
