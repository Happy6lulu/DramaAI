package com.dramaai.llm;

import org.springframework.stereotype.Component;

@Component
public class ShotFallback {
    private final StoryboardProperties settings;

    public ShotFallback(StoryboardProperties settings) {
        this.settings = settings;
    }

    public ShotDraftDTO apply(ShotDraftDTO shot) {
        String narration = shot.narrationText();
        int length = StoryboardText.trim(narration).length();
        if (length < settings.narrationMinLen() || length > settings.narrationMaxLen()) {
            narration = fitNarration(narration);
        }
        String prompt = shot.imagePrompt();
        if (StoryboardText.trim(prompt).isEmpty() || !ShotValidator.fitsTextColumn(prompt)) {
            prompt = "第 %d 镜，围绕当前剧情的主体、场景与光影构图".formatted(shot.shotIndex());
        }
        String motion = ShotValidator.cameraAllowed(shot.cameraMotion()) ? shot.cameraMotion() : "zoom_in";
        return new ShotDraftDTO(shot.shotIndex(), narration, prompt, motion);
    }

    String fitNarration(String value) {
        String narration = StoryboardText.trim(value);
        if (narration.length() > settings.narrationMaxLen()) {
            int limit = settings.narrationMaxLen();
            int end = StoryboardText.preferredEnd(narration, limit, settings.narrationMinLen());
            narration = StoryboardText.trim(narration.substring(0, end));
        }
        if (narration.length() < settings.narrationMinLen()) {
            String template = "故事继续，镜头聚焦当前情节。";
            narration = narration.isEmpty() ? template : narration + "。" + template;
            narration += template.repeat((settings.narrationMinLen() - 1) / template.length());
            narration = StoryboardText.trim(
                    narration.substring(0, StoryboardText.safeEnd(narration, settings.narrationMinLen())));
            narration += "。".repeat(settings.narrationMinLen() - narration.length());
        }
        return narration;
    }
}
