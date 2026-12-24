package com.dramaai.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;

@Component
public class JsonShotParser {
    private static final Pattern FENCE = Pattern.compile("(?ims)^\\h*```(?:json)?\\h*\\R(.*?)^\\h*```\\h*(?=\\R|$)");
    private static final int MAX_RESPONSE_CHARS = 262_144;
    private final ObjectReader reader;

    public JsonShotParser(ObjectMapper mapper) {
        reader = mapper.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public List<ShotDraftDTO> parseStoryboard(String raw) {
        JsonNode root = extract(raw, node -> node.isArray() || node.path("shots").isArray(), "分镜数组或含 shots 数组的对象");
        JsonNode items = root.isArray() ? root : root.get("shots");
        List<ShotDraftDTO> shots = new ArrayList<>();
        for (JsonNode item : items) {
            shots.add(toDraft(item));
        }
        return shots;
    }

    public ShotDraftDTO parseShot(String raw) {
        return toDraft(extract(raw, node -> node.isObject()
                && (field(node, "shot_index", "shotIndex") != null
                || field(node, "narration_text", "narrationText") != null
                || field(node, "image_prompt", "imagePrompt") != null
                || field(node, "camera_motion", "cameraMotion") != null), "单镜 JSON 对象"));
    }

    private JsonNode extract(String raw, Predicate<JsonNode> expected, String shape) {
        if (raw == null || raw.isBlank()) {
            throw new ParseException("模型响应为空，预期" + shape);
        }
        if (raw.length() > MAX_RESPONSE_CHARS) {
            throw new ParseException("模型响应过长，无法提取" + shape);
        }

        var blocks = FENCE.matcher(raw);
        while (blocks.find()) {
            JsonNode matched = findJson(blocks.group(1), expected);
            if (matched != null) {
                return matched;
            }
        }
        JsonNode matched = findJson(raw, expected);
        if (matched == null) {
            throw new ParseException("模型响应中未找到有效的" + shape + "，请检查 JSON 语法和结构");
        }
        return matched;
    }

    private JsonNode findJson(String text, Predicate<JsonNode> expected) {
        int start = -1;
        int depth = 0;
        boolean quoted = false;
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char current = text.charAt(i);
            if (quoted) {
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == '"') {
                    quoted = false;
                }
            } else if (current == '{' || current == '[') {
                if (depth++ == 0) {
                    start = i;
                }
            } else if (depth > 0 && current == '"') {
                quoted = true;
            } else if (depth > 0 && (current == '}' || current == ']') && --depth == 0) {
                try {
                    JsonNode node = reader.readValue(text.substring(start, i + 1));
                    if (expected.test(node)) {
                        return node;
                    }
                } catch (JsonProcessingException ignored) {
                    // Continue looking for another complete JSON value in the response.
                }
            }
        }
        return null;
    }

    private ShotDraftDTO toDraft(JsonNode node) {
        JsonNode index = field(node, "shot_index", "shotIndex");
        return new ShotDraftDTO(index != null && index.isIntegralNumber() && index.canConvertToInt() ? index.intValue() : null,
                text(field(node, "narration_text", "narrationText")),
                text(field(node, "image_prompt", "imagePrompt")),
                text(field(node, "camera_motion", "cameraMotion")));
    }

    private JsonNode field(JsonNode node, String snakeCase, String camelCase) {
        return node.has(snakeCase) ? node.get(snakeCase) : node.get(camelCase);
    }

    private String text(JsonNode node) {
        return node != null && node.isTextual() ? node.textValue() : null;
    }

    public static class ParseException extends RuntimeException {
        public ParseException(String message) {
            super(message);
        }
    }
}
