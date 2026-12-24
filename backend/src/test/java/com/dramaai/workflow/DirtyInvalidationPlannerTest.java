package com.dramaai.workflow;

import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ShotStatus;
import com.dramaai.llm.ShotDraftDTO;
import com.dramaai.workflow.DirtyInvalidationPlanner.Plan;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class DirtyInvalidationPlannerTest {
    private final DirtyInvalidationPlanner planner = new DirtyInvalidationPlanner();

    @Test
    void invalidatesOnlyDependentAssets() {
        assertEquals(new Plan(true, false, true, ShotStatus.PENDING), edit("新台词", "画面", "zoom_in"));
        assertEquals(new Plan(false, true, true, ShotStatus.AUDIO_DONE), edit("台词", "新画面", "zoom_in"));
        assertEquals(new Plan(false, false, true, ShotStatus.IMAGE_DONE), edit("台词", "画面", "pan_left"));
        assertEquals(new Plan(true, true, true, ShotStatus.PENDING), edit("新台词", "新画面", "pan_left"));
    }

    @Test
    void accountsForMissingAssetsAndInvalidFields() {
        StoryShot shot = completeShot();
        var motionEdit = new ShotDraftDTO(2, "台词", "画面", "pan_left");
        shot.setImageUrl(null);
        assertEquals(new Plan(false, false, true, ShotStatus.AUDIO_DONE), planner.forShotEdit(shot, motionEdit, true));
        shot.setAudioUrl(null);
        assertEquals(new Plan(false, false, true, ShotStatus.PENDING), planner.forShotEdit(shot, motionEdit, true));
        assertEquals(new Plan(false, false, true, ShotStatus.VALIDATION_ERROR),
                planner.forShotEdit(shot, new ShotDraftDTO(2, "台词", "画面", "invalid"), false));
    }

    @Test
    void ignoresEdgeWhitespaceForShotsAndAnchors() {
        var unchanged = new Plan(false, false, false, ShotStatus.DONE);
        assertEquals(unchanged, edit("台词", "画面", "zoom_in"));
        assertEquals(unchanged, edit("　台词\t", " 画面 ", "\nzoom_in "));
        assertFalse(DirtyInvalidationPlanner.changed("画风", " 画风　"));
    }

    @Test
    void anchorsPreserveAudioAndValidationErrorsAcrossShots() {
        StoryShot withAudio = completeShot();
        StoryShot withoutAudio = completeShot();
        withoutAudio.setAudioUrl(null);
        StoryShot invalid = completeShot();
        invalid.setStatus(ShotStatus.VALIDATION_ERROR);
        assertEquals(new Plan(false, true, true, ShotStatus.AUDIO_DONE), planner.forAnchorEdit(withAudio));
        assertEquals(new Plan(false, true, true, ShotStatus.PENDING), planner.forAnchorEdit(withoutAudio));
        assertEquals(new Plan(false, true, true, ShotStatus.VALIDATION_ERROR), planner.forAnchorEdit(invalid));
    }

    private Plan edit(String narration, String prompt, String motion) {
        return planner.forShotEdit(completeShot(), new ShotDraftDTO(2, narration, prompt, motion), true);
    }

    private static StoryShot completeShot() {
        StoryShot shot = new StoryShot();
        shot.setNarrationText("台词");
        shot.setImagePrompt("画面");
        shot.setCameraMotion("zoom_in");
        shot.setAudioUrl("audio");
        shot.setAudioDurationMs(1100L);
        shot.setImageUrl("image");
        shot.setVideoUrl("video");
        shot.setStatus(ShotStatus.DONE);
        return shot;
    }
}
