package com.dramaai.dto;

import com.dramaai.entity.StoryProject;
import com.dramaai.enums.ProjectStatus;

import java.time.LocalDateTime;
import java.util.List;

public record ProjectResponse(
        String id,
        String title,
        String novelText,
        String styleAnchor,
        String characterAnchor,
        ProjectStatus status,
        String finalVideoUrl,
        long totalDurationMs,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        List<ShotResponse> shots
) {
    public static ProjectResponse from(StoryProject project, List<ShotResponse> shots) {
        return new ProjectResponse(project.getId().toString(), project.getTitle(), project.getNovelText(),
                project.getStyleAnchor(), project.getCharacterAnchor(), project.getStatus(),
                project.getFinalVideoUrl(), project.getTotalDurationMs(),
                project.getCreatedAt(), project.getUpdatedAt(), shots);
    }
}
