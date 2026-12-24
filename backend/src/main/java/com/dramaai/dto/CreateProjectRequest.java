package com.dramaai.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateProjectRequest(
        @NotBlank(message = "title 不能为空")
        @Size(max = 255, message = "title 不能超过 255 字符")
        String title,
        @NotBlank(message = "novel_text 不能为空")
        String novelText,
        @NotBlank(message = "style_anchor 不能为空")
        String styleAnchor,
        @NotBlank(message = "character_anchor 不能为空")
        String characterAnchor
) {
}
