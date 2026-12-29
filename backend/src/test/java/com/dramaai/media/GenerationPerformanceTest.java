package com.dramaai.media;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.dramaai.entity.StoryProject;
import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ShotStatus;
import com.dramaai.enums.StepType;
import com.dramaai.llm.LlmClient;
import com.dramaai.llm.PromptAnchorBuilder;
import com.dramaai.mapper.GenTaskLogMapper;
import com.dramaai.mapper.StoryProjectMapper;
import com.dramaai.mapper.StoryShotMapper;
import com.dramaai.service.ProjectService;
import com.dramaai.workflow.GenerationWorkflow;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named = "test.generation.performance", matches = "true")
class GenerationPerformanceTest {
    @TempDir Path directory;

    @Test
    void fiveShotsWithMockIoAndRealFfmpeg() throws Exception {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "performance");
        TableInfoHelper.initTableInfo(assistant, StoryShot.class);
        TableInfoHelper.initTableInfo(assistant, StoryProject.class);
        for (int run = 0; run <= 3; run++) {
            measure(directory.resolve("run-" + run), run);
        }
    }

    private void measure(Path path, int sample) throws Exception {
        var props = MediaTestSupport.properties(path, "");
        var storage = new MediaStorageService(props);
        var tts = new Timing();
        var image = new Timing();
        var io = new Timing();
        var encoding = new Timing();
        var copy = new Timing();
        var processes = new MediaProcessRunner() {
            @Override
            String run(List<String> command, Path workdir, Duration timeout, String operation, String taskId) {
                Timing timing = switch (operation) {
                    case "FFmpeg 单镜渲染" -> encoding;
                    case "FFmpeg 流复制拼接" -> copy;
                    default -> null;
                };
                if (timing == null) {
                    return super.run(command, workdir, timeout, operation, taskId);
                }
                int threads = Integer.getInteger("test.generation.encoderThreads", 0);
                if (timing == encoding && threads > 0) {
                    var tuned = new java.util.ArrayList<>(command);
                    tuned.addAll(tuned.size() - 1, List.of("-threads:v", Integer.toString(threads)));
                    command = tuned;
                }
                long started = timing.begin();
                try {
                    return super.run(command, workdir, timeout, operation, taskId);
                } finally {
                    timing.end(started);
                }
            }
        };
        var probe = new MediaProbeService(processes, MediaTestSupport.MAPPER, props);
        var composer = new FfmpegShotVideoComposer(storage, processes, probe, props);
        var fixture = new ShotMediaContext(1, 1, 1, 1);
        Path audio = storage.shotFile(fixture, "audio.mp3");
        Path frame = storage.shotFile(fixture, "image.png");
        Files.createDirectories(audio.getParent());
        fixture(processes, props, "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=1.6",
                "-c:a", "libmp3lame", audio.toString());
        fixture(processes, props, "-f", "lavfi", "-i", "testsrc2=size=720x1280:rate=1",
                "-frames:v", "1", "-threads:v", "1", "-update", "1", frame.toString());
        long duration = probe.probe(audio, "fixture").durationMs();
        var subtitles = new SubtitleBuilder(16);
        var cues = subtitles.build("夜色渐深，长街灯火初亮。", duration);
        byte[] srt = subtitles.toSrt(cues).getBytes(java.nio.charset.StandardCharsets.UTF_8);

        var llm = mock(LlmClient.class);
        when(llm.splitToShots(anyString(), anyString(), anyString())).thenAnswer(call -> {
            Thread.sleep(300);
            return "zoom_in,zoom_out,pan_left,zoom_in,zoom_out";
        });
        TtsClient voices = (shot, text) -> {
            delay(tts, io, 400);
            Path output = storage.shotFile(shot, "audio.mp3");
            try {
                if (!output.equals(audio)) {
                    storage.save(output, Files.readAllBytes(audio));
                }
                storage.save(storage.shotFile(shot, "shot.srt"), srt);
            } catch (java.io.IOException exception) {
                throw new java.io.UncheckedIOException(exception);
            }
            return new TtsClient.AudioClip(storage.url(output), duration, "mock-tts", 400, cues);
        };
        ImageClient images = (shot, text) -> {
            delay(image, io, 700);
            Path output = storage.shotFile(shot, "image.png");
            try {
                if (!output.equals(frame)) {
                    storage.save(output, Files.readAllBytes(frame));
                }
            } catch (java.io.IOException exception) {
                throw new java.io.UncheckedIOException(exception);
            }
            return new ImageClient.ImageAsset(storage.url(output), "mock-image", 700);
        };
        var shotMapper = mock(StoryShotMapper.class);
        when(shotMapper.update(isNull(), any())).thenReturn(1);
        var workflow = new GenerationWorkflow(mock(ProjectService.class), mock(StoryProjectMapper.class), shotMapper,
                mock(GenTaskLogMapper.class), voices, images, composer, new PromptAnchorBuilder());
        var project = new StoryProject();
        project.setId(1L);
        project.setStyleAnchor("watercolor");
        project.setCharacterAnchor("traveler");
        project.setTotalDurationMs(0L);

        long started = System.nanoTime();
        String[] motions = llm.splitToShots("Offline test", "watercolor", "traveler").split(",");
        long llmMs = millis(System.nanoTime() - started);
        List<StoryShot> shots = IntStream.range(0, motions.length).mapToObj(index -> {
            var shot = new StoryShot();
            shot.setId(index + 1L);
            shot.setProjectId(project.getId());
            shot.setShotIndex(index + 1);
            shot.setVersion(1);
            shot.setStatus(ShotStatus.PENDING);
            shot.setCameraMotion(motions[index]);
            shot.setNarrationText("Offline narration " + index);
            shot.setImagePrompt("Offline image " + index);
            return shot;
        }).toList();
        generate(workflow, project, shots);
        long totalMs = millis(System.nanoTime() - started);
        assertTrue(Files.size(storage.finalFile(project.getId())) > 0);
        System.out.printf("GENERATION_PERF sample=%d total_ms=%d llm_ms=%d tts_sum_ms=%d image_sum_ms=%d "
                        + "encode_sum_ms=%d copy_ms=%d io_peak=%d tts_peak_1s=%d image_peak_1s=%d encode_peak=%d%n",
                sample, totalMs, llmMs, tts.totalMs(), image.totalMs(), encoding.totalMs(), copy.totalMs(),
                io.peak.get(), tts.peakStartsPerSecond(), image.peakStartsPerSecond(), encoding.peak.get());
    }

    private static void generate(GenerationWorkflow workflow, StoryProject project, List<StoryShot> shots) {
        if (Boolean.getBoolean("test.generation.cursor")) {
            for (var shot : shots) {
                for (var step : GenerationWorkflow.SHOT_STEPS) {
                    assertNull(workflow.renderAsyncStep(project, shots, shot, step));
                }
            }
        } else {
            try (var workers = Executors.newFixedThreadPool(4); var io = Executors.newVirtualThreadPerTaskExecutor()) {
                var pending = shots.stream().map(shot ->
                        CompletableFuture.runAsync(() -> {
                            var results = workflow.prepareAsyncAssets(project, shot,
                                    List.of(StepType.TTS, StepType.IMAGE), io);
                            results.forEach(result -> assertNull(result.error()));
                            workflow.saveAsyncSteps(shot, results);
                        }, workers).thenRunAsync(() -> {
                            var render = workflow.prepareAsyncStep(project, shot, StepType.FFMPEG_SHOT);
                            assertNull(render.error());
                            workflow.saveAsyncSteps(shot, List.of(render));
                        }, workers)).toArray(CompletableFuture[]::new);
                CompletableFuture.allOf(pending).join();
            }
        }
        assertNull(workflow.renderAsyncStep(project, shots, null, StepType.FFMPEG_CONCAT));
    }

    private static void fixture(MediaProcessRunner processes, MediaProperties props, String... args) {
        var command = new java.util.ArrayList<>(List.of(props.video().ffmpegPath(), "-loglevel", "error", "-y"));
        command.addAll(List.of(args));
        processes.run(command, null, Duration.ofSeconds(20), "fixture", null);
    }

    private static void delay(Timing stage, Timing io, long duration) {
        long overlap = io.begin();
        long started = stage.begin();
        try {
            Thread.sleep(duration);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        } finally {
            stage.end(started);
            io.end(overlap);
        }
    }

    private static long millis(long nanoseconds) {
        return TimeUnit.NANOSECONDS.toMillis(nanoseconds);
    }

    private static class Timing {
        private final ConcurrentLinkedQueue<Long> starts = new ConcurrentLinkedQueue<>();
        private final LongAdder elapsed = new LongAdder();
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger peak = new AtomicInteger();

        long begin() {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            long started = System.nanoTime();
            starts.add(started);
            return started;
        }

        void end(long started) {
            elapsed.add(System.nanoTime() - started);
            active.decrementAndGet();
        }

        long totalMs() {
            return millis(elapsed.sum());
        }

        long peakStartsPerSecond() {
            return starts.stream().mapToLong(start -> starts.stream()
                    .filter(time -> time >= start && time - start < TimeUnit.SECONDS.toNanos(1)).count())
                    .max().orElse(0);
        }
    }
}
