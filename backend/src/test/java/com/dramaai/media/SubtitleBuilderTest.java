package com.dramaai.media;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubtitleBuilderTest {
    private final SubtitleBuilder subtitles = new SubtitleBuilder(16);

    @Test
    void splitsChineseAndEnglishPunctuationAndWeightsByContent() {
        var cues = subtitles.build("夜色沉沉，The wind! 门外有人。", 1501);
        assertEquals(List.of("夜色沉沉，", "The wind!", "门外有人。"), cues.stream().map(SubtitleBuilder.Cue::text).toList());
        assertEquals(400, cues.getFirst().endMs());
        assertTimeline(cues, 1501);
    }

    @Test
    void wrapsLongUnpunctuatedTextByUnicodeCodePoints() {
        String text = "天地玄黄宇宙洪荒日月盈昃辰宿列张🎞寒来暑往秋收冬藏";
        var cues = subtitles.build(text, 2037);
        assertTrue(cues.size() > 1);
        assertTrue(cues.stream().allMatch(cue -> cue.text().codePointCount(0, cue.text().length()) <= 16));
        assertEquals(text, String.join("", cues.stream().map(SubtitleBuilder.Cue::text).toList()));
        assertTimeline(cues, 2037);
    }

    @Test
    void mergesShortTailAndWritesStandardSrt() {
        var cues = subtitles.build("她缓缓走进大门。哦！", 1234);
        assertEquals(1, cues.size());
        assertEquals("1\n00:00:00,000 --> 00:00:01,234\n她缓缓走进大门。哦！\n\n", subtitles.toSrt(cues));
        assertTimeline(cues, 1234);
    }

    @Test
    void evenlyCoversTinyAndRoundedDurations() {
        var cues = new SubtitleBuilder(4).build("一二三四五六七八九十", 2);
        assertEquals(2, cues.size());
        assertTimeline(cues, 2);
    }

    private static void assertTimeline(List<SubtitleBuilder.Cue> cues, long duration) {
        long end = 0;
        for (var cue : cues) {
            assertEquals(end, cue.startMs());
            assertTrue(cue.endMs() > cue.startMs());
            end = cue.endMs();
        }
        assertEquals(duration, end);
    }
}
