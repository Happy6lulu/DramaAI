package com.dramaai.dto;

import com.dramaai.llm.StoryboardText;

public record UpdateShotRequest(String narrationText, String imagePrompt, String cameraMotion) {
    public UpdateShotRequest {
        narrationText = StoryboardText.trim(narrationText);
    }
}
