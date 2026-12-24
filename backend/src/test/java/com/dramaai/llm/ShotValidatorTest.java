package com.dramaai.llm;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShotValidatorTest {
    private final ShotValidator validator = new ShotValidator(new StoryboardProperties(1, 2, 1, 300, 2, false));

    @Test
    void collectsAllGlobalAndFieldErrorsTogether() {
        var errors = validator.validate(List.of(
                new ShotDraftDTO(1, "  ", "", "tilt_up"),
                new ShotDraftDTO(1, "字".repeat(301), "合格画面", null),
                new ShotDraftDTO(null, "合格台词", "\u00a0", "zoom_in")
        ));

        assertEquals(List.of("shots", "narration_text", "image_prompt", "camera_motion",
                        "shot_index", "narration_text", "camera_motion", "shot_index", "image_prompt"),
                errors.stream().map(ValidationError::field).toList());
        assertEquals(5, errors.stream().filter(error -> Integer.valueOf(1).equals(error.shotIndex())).count());
        assertTrue(errors.stream().anyMatch(error -> error.shotIndex() == null && error.reason().contains("重复")));
    }

    @Test
    void acceptsOneShotAndMatchesFrontendLengthAndMotion() {
        assertTrue(validator.validate(List.of(
                new ShotDraftDTO(1, "\uFEFF" + "🙂".repeat(150) + "\u00a0", "景", "pan_left"))).isEmpty());
        assertEquals("shots", validator.validate(List.of()).getFirst().field());
    }

    @Test
    void reportsGapsInShotIndexes() {
        var errors = validator.validate(List.of(
                new ShotDraftDTO(1, "开门。", "门前", "zoom_in"),
                new ShotDraftDTO(3, "进屋。", "屋内", "pan_left")
        ));
        assertEquals(new ValidationError(null, "shot_index", "镜号 3 超出 1–2，镜号须连续"), errors.getFirst());
        assertEquals(1, errors.size());
    }
}
