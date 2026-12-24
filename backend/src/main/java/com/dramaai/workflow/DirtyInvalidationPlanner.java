package com.dramaai.workflow;

import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ShotStatus;
import com.dramaai.llm.ShotDraftDTO;
import com.dramaai.llm.StoryboardText;
import org.springframework.stereotype.Component;

@Component
public class DirtyInvalidationPlanner {
    public Plan forShotEdit(StoryShot shot, ShotDraftDTO draft, boolean valid) {
        boolean audio = changed(shot.getNarrationText(), draft.narrationText());
        boolean image = changed(shot.getImagePrompt(), draft.imagePrompt());
        boolean video = audio || image || changed(shot.getCameraMotion(), draft.cameraMotion());
        ShotStatus status = shot.getStatus();
        if (!valid) {
            status = ShotStatus.VALIDATION_ERROR;
        } else if (video || status == ShotStatus.VALIDATION_ERROR) {
            status = rollback(shot, audio, image);
        }
        return new Plan(audio, image, video, status);
    }

    public Plan forAnchorEdit(StoryShot shot) {
        ShotStatus status = shot.getStatus() == ShotStatus.VALIDATION_ERROR
                ? ShotStatus.VALIDATION_ERROR : rollback(shot, false, true);
        return new Plan(false, true, true, status);
    }

    public static boolean changed(String before, String after) {
        return !StoryboardText.trim(before).equals(StoryboardText.trim(after));
    }

    private static ShotStatus rollback(StoryShot shot, boolean clearAudio, boolean clearImage) {
        if (clearAudio || shot.getAudioUrl() == null) {
            return ShotStatus.PENDING;
        }
        return clearImage || shot.getImageUrl() == null ? ShotStatus.AUDIO_DONE : ShotStatus.IMAGE_DONE;
    }

    public record Plan(boolean clearAudio, boolean clearImage, boolean clearVideo, ShotStatus status) {
    }
}
