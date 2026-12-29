package com.dramaai.media;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.dramaai.media.MediaTestSupport.MAPPER;
import static com.dramaai.media.MediaTestSupport.properties;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FfmpegShotVideoComposerTest {
    @TempDir Path directory;

    @Test
    void assemblesFixedOutputWithRelativeSubtitleAndEscapesConcatPaths() {
        var props = properties(directory, "");
        var storage = new MediaStorageService(props);
        var processes = new MediaProcessRunner();
        var composer = new FfmpegShotVideoComposer(storage, processes, new MediaProbeService(processes, MAPPER, props), props);
        var shot = new ShotMediaContext(3, 5, 1, 1);
        Path audio = storage.shotFile(shot, "audio.mp3");
        Path image = storage.shotFile(shot, "image.png");
        Path output = storage.shotFile(shot, "shot.mp4");
        var request = new ShotVideoComposer.ShotRenderRequest(shot, storage.url(audio), 1253, storage.url(image), "pan_left");

        var command = composer.renderCommand(request, image, audio, output, true);
        String filter = command.get(command.indexOf("-vf") + 1);
        assertTrue(filter.contains("scale=720:1280:force_original_aspect_ratio=increase,crop=720:1280"));
        assertTrue(filter.contains("zoompan="));
        assertTrue(filter.contains("subtitles=shot.srt:force_style='FontName=Microsoft YaHei"));
        assertFalse(filter.contains("\\"));
        assertFalse(composer.renderCommand(request, image, audio, output, false).stream()
                .anyMatch(argument -> argument.contains("subtitles=")));
        assertEquals("1.253", command.get(command.indexOf("-t") + 1));
        assertEquals("12800", command.get(command.indexOf("-video_track_timescale") + 1));

        Path list = directory.resolve("concat_list.txt");
        var copy = composer.copyCommand(list, output);
        assertEquals("copy", copy.get(copy.indexOf("-c") + 1));
        assertEquals("0", copy.get(copy.indexOf("-safe") + 1));
        assertTrue(FfmpegShotVideoComposer.concatEntry(directory.resolve("Director's cut/shot.mp4"))
                .endsWith("Director'\\''s cut/shot.mp4'\n"));
        assertThrows(IllegalArgumentException.class, () -> storage.resolve("/media/projects/3/../final.mp4"));
        assertThrows(IllegalArgumentException.class, () -> storage.resolve("/media/projects/3/%2e%2e/final.mp4"));
    }

    @Test
    void rendersSynthesizedInputsAndBenchmarksConcat() throws Exception {
        var props = properties(directory.resolve("Director's cut"), "");
        var storage = new MediaStorageService(props);
        var processes = new MediaProcessRunner();
        for (String executable : List.of(props.video().ffmpegPath(), props.video().ffprobePath())) {
            try {
                processes.run(List.of(executable, "-version"), null, Duration.ofSeconds(5), "version", null);
            } catch (MediaCallException exception) {
                assumeTrue(false, executable + " unavailable: " + exception.getMessage());
            }
        }
        var probe = new MediaProbeService(processes, MAPPER, props);
        var composer = new FfmpegShotVideoComposer(storage, processes, probe, props);
        var subtitles = new SubtitleBuilder(16);
        var videos = new ArrayList<String>();
        MediaProbeService.ProbeResult first = null;
        long expectedDuration = 0;
        List<String> motions = List.of("zoom_in", "zoom_out", "pan_left");
        for (int index = 0; index < motions.size(); index++) {
            var assets = new ShotMediaContext(3, index + 1L, index + 1, 1);
            var render = new ShotMediaContext(assets.projectId(), assets.shotId(), assets.shotIndex(), 2);
            Path audio = storage.shotFile(assets, "audio.mp3");
            Path image = storage.shotFile(assets, "image.png");
            Files.createDirectories(audio.getParent());
            runFixture(processes, props, "-f", "lavfi", "-i", "testsrc2=size=640x480:rate=1",
                    "-frames:v", "1", "-threads:v", "1", "-update", "1", image.toString());
            String seconds = List.of("1.287", "1.871", "2.527").get(index);
            runFixture(processes, props, "-f", "lavfi", "-i", "anoisesrc=r=44100:a=0.12:d=" + seconds,
                    "-c:a", "libmp3lame", audio.toString());
            long duration = probe.probe(audio, "fixture").durationMs();
            expectedDuration += duration;
            var cues = subtitles.build("夜色渐深，长街灯火初亮。", duration);
            storage.save(storage.shotFile(assets, "shot.srt"), subtitles.toSrt(cues).getBytes(StandardCharsets.UTF_8));

            String audioUrl = storage.url(audio);
            String imageUrl = storage.url(image);
            if (index == 0) {
                audioUrl = storage.preserveCachedArtifact(audioUrl, "a".repeat(64));
                imageUrl = storage.preserveCachedArtifact(imageUrl, "b".repeat(64));
            }
            var video = composer.renderShot(new ShotVideoComposer.ShotRenderRequest(render, audioUrl,
                    duration, imageUrl, motions.get(index)));
            videos.add(video.videoUrl());
            var result = probe.probe(storage.resolve(video.videoUrl()), video.externalTaskId());
            assertTrue(Math.abs(duration - result.durationMs()) <= 40);
            assertEquals(new MediaProbeService.VideoStream("h264", 720, 1280, "yuv420p", "25/1", "1/12800"), result.video());
            assertEquals(new MediaProbeService.AudioStream("aac", 44100, 2, "stereo"), result.audio());
            if (first == null) {
                first = result;
            } else {
                assertEquals(first.video(), result.video());
                assertEquals(first.audio(), result.audio());
            }
        }

        var finalResult = composer.concatShots(videos, 3L);
        Path finalPath = storage.resolve(finalResult.finalVideoUrl());
        byte[] original = Files.readAllBytes(finalPath);
        var finalProbe = probe.probe(finalPath, finalResult.externalTaskId());
        assertEquals(first.video(), finalProbe.video());
        assertEquals(first.audio(), finalProbe.audio());
        assertEquals(finalProbe.durationMs(), finalResult.totalDurationMs());
        assertTrue(Math.abs(expectedDuration - finalResult.totalDurationMs()) <= 150);

        var performance = composer.benchmarkConcat(3, videos);
        assertArrayEquals(original, Files.readAllBytes(finalPath));
        assertTrue(performance.copyMs() > 0);
        assertTrue(performance.reencodeMs() > 0);
        System.out.printf(Locale.ROOT, "MEDIA_BENCHMARK %d %d %.3f%n",
                performance.copyMs(), performance.reencodeMs(), performance.speedup());
    }

    private static void runFixture(MediaProcessRunner runner, MediaProperties props, String... arguments) {
        var command = new ArrayList<>(List.of(props.video().ffmpegPath(), "-hide_banner", "-loglevel", "error", "-y"));
        command.addAll(List.of(arguments));
        runner.run(command, null, Duration.ofSeconds(30), "合成测试素材", "fixture");
    }
}
