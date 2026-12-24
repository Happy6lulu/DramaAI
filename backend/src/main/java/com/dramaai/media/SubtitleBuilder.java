package com.dramaai.media;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class SubtitleBuilder {
    private static final String PUNCTUATION = "，。！？；：、,.!?;:";
    private final int maxChars;

    public SubtitleBuilder(@Value("${dramaai.media.subtitle-max-chars:16}") int maxChars) {
        if (maxChars < 2) {
            throw new IllegalArgumentException("subtitle-max-chars must be at least 2");
        }
        this.maxChars = maxChars;
    }

    public List<Cue> build(String narration, long durationMs) {
        if (durationMs <= 0) {
            throw new IllegalArgumentException("字幕需要正数时长");
        }
        String text = narration.strip().replaceAll("(?U)\\s+", " ");
        List<String> parts = new ArrayList<>();
        int clauseStart = 0;
        for (int offset = 0; offset < text.length();) {
            int point = text.codePointAt(offset);
            offset += Character.charCount(point);
            if (PUNCTUATION.indexOf(point) >= 0
                    && (offset == text.length() || PUNCTUATION.indexOf(text.codePointAt(offset)) < 0)
                    && weight(text.substring(clauseStart, offset)) >= 3) {
                wrap(text.substring(clauseStart, offset), parts);
                clauseStart = offset;
            }
        }
        wrap(text.substring(clauseStart), parts);
        mergeShortTail(parts);
        parts.removeIf(String::isBlank);

        if (parts.isEmpty()) {
            return List.of();
        }
        while (parts.size() > durationMs) {
            int last = parts.size() - 1;
            parts.set(last - 1, parts.get(last - 1) + parts.remove(last));
        }
        long totalWeight = parts.stream().mapToLong(SubtitleBuilder::weight).sum();
        long start = 0;
        long cumulativeWeight = 0;
        List<Cue> cues = new ArrayList<>(parts.size());
        for (int index = 0; index < parts.size(); index++) {
            String content = parts.get(index).strip();
            cumulativeWeight += weight(content);
            long proportional = Math.round((double) cumulativeWeight / totalWeight * durationMs);
            long end = Math.clamp(proportional, start + 1, durationMs - (parts.size() - index - 1));
            cues.add(new Cue(content, start, end));
            start = end;
        }
        return List.copyOf(cues);
    }

    public String toSrt(List<Cue> cues) {
        var result = new StringBuilder();
        for (int index = 0; index < cues.size(); index++) {
            Cue cue = cues.get(index);
            result.append(index + 1).append('\n').append(timestamp(cue.startMs())).append(" --> ")
                    .append(timestamp(cue.endMs())).append('\n').append(cue.text()).append("\n\n");
        }
        return result.toString();
    }

    private void mergeShortTail(List<String> parts) {
        int last = parts.size() - 1;
        if (last < 1 || weight(parts.get(last)) >= 3 || parts.get(last).isBlank()) {
            return;
        }
        String before = parts.get(last - 1);
        String tail = parts.get(last);
        int combined = length(before) + length(tail);
        if (combined <= maxChars) {
            parts.set(last - 1, before + tail);
            parts.remove(last);
        } else if (maxChars >= 4) {
            int split = before.offsetByCodePoints(0, combined / 2);
            parts.set(last - 1, before.substring(0, split));
            parts.set(last, before.substring(split) + tail);
        }
    }

    private void wrap(String clause, List<String> parts) {
        int start = 0;
        int remaining = length(clause);
        while (remaining > maxChars) {
            int size = maxChars;
            if (maxChars >= 4 && remaining - size <= 2) {
                size = remaining - 3;
            }
            int end = clause.offsetByCodePoints(start, size);
            parts.add(clause.substring(start, end));
            start = end;
            remaining -= size;
        }
        if (start < clause.length()) {
            parts.add(clause.substring(start));
        }
    }

    private static int length(CharSequence text) {
        return Character.codePointCount(text, 0, text.length());
    }

    private static long weight(CharSequence text) {
        long significant = text.codePoints().filter(point -> !Character.isWhitespace(point)
                && PUNCTUATION.indexOf(point) < 0).count();
        return Math.max(1L, significant);
    }

    private static String timestamp(long milliseconds) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", milliseconds / 3_600_000,
                milliseconds / 60_000 % 60, milliseconds / 1000 % 60, milliseconds % 1000);
    }

    public record Cue(String text, long startMs, long endMs) {
    }
}
