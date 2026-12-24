package com.dramaai.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PromptAnchorBuilderTest {
    private final PromptAnchorBuilder builder = new PromptAnchorBuilder();

    @Test
    void prependsBothAnchorsAndLeavesRawImagePromptIntact() {
        var shot = new ShotDraftDTO(1, "雨势渐急。", "  石阶上的雨水  ", "zoom_in");
        assertEquals("画风锚点：国风厚涂\n角色锚点：黑发白衣\n石阶上的雨水",
                builder.build(" 国风厚涂 ", "黑发白衣", shot.imagePrompt()));
        assertEquals("  石阶上的雨水  ", shot.imagePrompt());
        assertEquals("雨夜", builder.build(null, " ", " 雨夜 "));
    }
}
