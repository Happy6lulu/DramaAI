package com.dramaai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateShotRequest(
        @NotBlank(message = "narration_text 不能为空")
        @Size(max = 300, message = "narration_text 不能超过 300 字符，建议拆分成两镜")
        String narrationText,
        @NotBlank(message = "image_prompt 不能为空")
        String imagePrompt,
        @NotBlank(message = "camera_motion 不能为空")
        @Pattern(regexp = "zoom_in|zoom_out|pan_left", message = "camera_motion 必须为 zoom_in、zoom_out 或 pan_left")
        String cameraMotion
) {
    public UpdateShotRequest {
        if (narrationText != null) {
            narrationText = narrationText.strip();
        }
    }
}
