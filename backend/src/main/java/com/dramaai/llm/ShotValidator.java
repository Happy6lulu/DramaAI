package com.dramaai.llm;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class ShotValidator {
    public static final List<String> CAMERA_MOTIONS = List.of("zoom_in", "zoom_out", "pan_left");
    private static final int MYSQL_TEXT_BYTES = 65_535;

    private final StoryboardProperties settings;

    public ShotValidator(StoryboardProperties settings) {
        this.settings = settings;
    }

    public List<ValidationError> validate(List<ShotDraftDTO> shots) {
        List<ValidationError> errors = new ArrayList<>();
        if (shots.isEmpty()) {
            errors.add(new ValidationError(null, "shots", "分镜列表为空"));
        } else if (shots.size() < settings.minShots() || shots.size() > settings.maxShots()) {
            errors.add(new ValidationError(null, "shots",
                    "分镜数须为 %d–%d，实际 %d".formatted(settings.minShots(), settings.maxShots(), shots.size())));
        }

        Set<Integer> indexes = new HashSet<>();
        for (int i = 0; i < shots.size(); i++) {
            ShotDraftDTO shot = shots.get(i);
            Integer index = shot.shotIndex();
            if (index == null || index <= 0) {
                errors.add(new ValidationError(null, "shot_index", "第 %d 项缺少有效的正整数镜号".formatted(i + 1)));
            } else {
                if (!indexes.add(index)) {
                    errors.add(new ValidationError(null, "shot_index", "镜号 %d 重复".formatted(index)));
                }
                if (index > shots.size()) {
                    errors.add(new ValidationError(null, "shot_index",
                            "镜号 %d 超出 1–%d，镜号须连续".formatted(index, shots.size())));
                }
            }
            errors.addAll(validateShot(shot));
        }
        return errors;
    }

    public List<ValidationError> validateShot(ShotDraftDTO shot) {
        List<ValidationError> errors = new ArrayList<>();
        Integer index = shot.shotIndex();
        String narration = StoryboardText.trim(shot.narrationText());
        if (narration.isEmpty()) {
            errors.add(new ValidationError(index, "narration_text", "解说台词不能为空"));
        } else if (narration.length() < settings.narrationMinLen() || narration.length() > settings.narrationMaxLen()) {
            errors.add(new ValidationError(index, "narration_text", "解说台词须为 %d–%d 字符，实际 %d"
                    .formatted(settings.narrationMinLen(), settings.narrationMaxLen(), narration.length())));
        }

        String prompt = StoryboardText.trim(shot.imagePrompt());
        if (prompt.isEmpty()) {
            errors.add(new ValidationError(index, "image_prompt", "缺少画面描述"));
        } else if (!fitsTextColumn(shot.imagePrompt())) {
            errors.add(new ValidationError(index, "image_prompt", "画面描述超过 TEXT 字段容量"));
        }

        if (!cameraAllowed(shot.cameraMotion())) {
            errors.add(new ValidationError(index, "camera_motion", "运镜须为 " + String.join("、", CAMERA_MOTIONS)));
        }
        return errors;
    }

    public static boolean cameraAllowed(String motion) {
        return motion != null && CAMERA_MOTIONS.contains(motion);
    }

    public static boolean fitsTextColumn(String value) {
        return value != null && value.getBytes(StandardCharsets.UTF_8).length <= MYSQL_TEXT_BYTES;
    }
}
