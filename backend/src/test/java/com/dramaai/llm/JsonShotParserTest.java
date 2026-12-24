package com.dramaai.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonShotParserTest {
    private final JsonShotParser parser = new JsonShotParser(new ObjectMapper());

    @Test
    void extractsFencedArrayWithProseAndBracketsInsideStrings() {
        var shots = parser.parseStoryboard("""
                分镜草案（可供确认）
                ```json
                [{"shot_index":1,"narration_text":"镜中有 [雨] 和 {树}","image_prompt":"雨夜","camera_motion":"pan_left"}]
                ```
                草案结束。
                """);
        assertEquals(1, shots.size());
        assertEquals(new ShotDraftDTO(1, "镜中有 [雨] 和 {树}", "雨夜", "pan_left"), shots.getFirst());
    }

    @Test
    void acceptsBareJsonAfterProseAndCamelCaseInsideEnvelope() {
        var shots = parser.parseStoryboard("""
                Model notes [ignored], then
                {"shots":[{"shotIndex":1,"narrationText":"开门","imagePrompt":"门前","cameraMotion":"zoom_in"}]}
                end
                """);
        assertEquals("开门", shots.getFirst().narrationText());
        assertEquals("雨夜", parser.parseShot("结果：{\"shot_index\":1,\"image_prompt\":\"雨夜\"}。").imagePrompt());
    }

    @Test
    void reportsMalformedJsonAndWrongShapes() {
        var failure = assertThrows(JsonShotParser.ParseException.class,
                () -> parser.parseStoryboard("草案 [{\"shot_index\":1,}]"));
        assertTrue(failure.getMessage().contains("JSON"));
        assertThrows(JsonShotParser.ParseException.class, () -> parser.parseShot("[]"));
        assertThrows(JsonShotParser.ParseException.class, () -> parser.parseStoryboard(null));
    }
}
