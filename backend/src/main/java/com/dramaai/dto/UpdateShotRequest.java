package com.dramaai.dto;

import com.dramaai.llm.StoryboardText;
import jakarta.validation.constraints.NotNull;

public record UpdateShotRequest(@NotNull String narrationText, @NotNull String imagePrompt, @NotNull String cameraMotion) {
    public UpdateShotRequest {
        if (narrationText != null) {
            narrationText = StoryboardText.trim(narrationText);
        }
        if (cameraMotion != null) {
            cameraMotion = StoryboardText.trim(cameraMotion);
        }
    }
}
