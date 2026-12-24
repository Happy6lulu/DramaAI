package com.dramaai.llm;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class PromptAnchorBuilder {
    public String build(String styleAnchor, String characterAnchor, String imagePrompt) {
        List<String> sections = new ArrayList<>(3);
        append(sections, "画风锚点：", styleAnchor);
        append(sections, "角色锚点：", characterAnchor);
        append(sections, "", imagePrompt);
        return String.join("\n", sections);
    }

    private void append(List<String> sections, String label, String value) {
        String text = StoryboardText.trim(value);
        if (!text.isEmpty()) {
            sections.add(label + text);
        }
    }
}
