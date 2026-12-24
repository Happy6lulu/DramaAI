package com.dramaai.llm;

import java.util.List;

public interface LlmClient {
    List<ShotDraft> generateStoryboard(StoryboardInput input);

    record StoryboardInput(String title, String novelText, String styleAnchor, String characterAnchor) {
    }

    record ShotDraft(String narrationText, String imagePrompt, String cameraMotion) {
    }
}
