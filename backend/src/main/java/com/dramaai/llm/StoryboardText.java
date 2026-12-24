package com.dramaai.llm;

import java.util.regex.Pattern;

public final class StoryboardText {
    // ECMAScript trim whitespace. String.length uses the same UTF-16 units as the frontend.
    private static final String SPACE = "[\\p{Zs}\\u0009-\\u000D\\u2028\\u2029\\uFEFF]";
    private static final Pattern EDGE_SPACE = Pattern.compile("^" + SPACE + "+|" + SPACE + "+$");
    private static final String BREAKS = "。！？；，、：.!?;,\n";

    private StoryboardText() {
    }

    public static String trim(String value) {
        return value == null ? "" : EDGE_SPACE.matcher(value).replaceAll("");
    }

    static int safeEnd(String text, int limit) {
        int end = Math.min(text.length(), limit);
        if (end > 0 && end < text.length() && Character.isSurrogatePair(text.charAt(end - 1), text.charAt(end))) {
            return end - 1;
        }
        return end;
    }

    static int preferredEnd(String text, int limit, int minimum) {
        int end = safeEnd(text, limit);
        for (int index = end; index >= Math.max(1, minimum); index--) {
            if (BREAKS.indexOf(text.charAt(index - 1)) >= 0) {
                return index;
            }
        }
        return end;
    }
}
