package com.dramaai.media;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "dramaai.media.provider", havingValue = "siliconflow")
public class FfmpegShotVideoComposer implements ShotVideoComposer {
    private final MediaStorageService storage;
    private final MediaProcessRunner processes;
    private final MediaProbeService probe;
    private final MediaProperties.Video settings;
    private final Semaphore renderSlots;

    FfmpegShotVideoComposer(MediaStorageService storage, MediaProcessRunner processes,
                            MediaProbeService probe, MediaProperties properties) {
        this(storage, processes, probe, properties, 2);
    }

    @Autowired
    FfmpegShotVideoComposer(MediaStorageService storage, MediaProcessRunner processes, MediaProbeService probe,
                            MediaProperties properties, @Value("${dramaai.media.video.render-concurrency:2}") int concurrency) {
        this.storage = storage;
        this.processes = processes;
        this.probe = probe;
        settings = properties.video();
        if (concurrency < 1 || settings.width() < 2 || settings.width() % 2 != 0 || settings.height() < 2 || settings.height() % 2 != 0
                || settings.fps() < 1 || settings.videoTrackTimescale() < 1 || settings.audioSampleRate() < 1
                || settings.audioChannels() < 1 || settings.timeoutSeconds() < 1
                || settings.burnSubtitles() && !settings.subtitleFont().matches("[\\p{L}\\p{N} _-]{1,80}")) {
            throw new IllegalArgumentException("FFmpeg 输出或字幕配置无效");
        }
        renderSlots = new Semaphore(concurrency, true);
    }

    @Override
    public boolean canReuse(String url) {
        return storage.isAvailable(url);
    }

    @Override
    public ShotRenderResult renderShot(ShotRenderRequest request) {
        long started = System.nanoTime();
        String taskId = "ffmpeg-shot-" + request.shot().shotId() + "-" + UUID.randomUUID();
        var destination = storage.shotFile(request.shot(), "shot.mp4");
        try {
            var audio = storage.resolve(request.audioUrl());
            var image = storage.resolve(request.imageUrl());
            Path shotRoot = destination.getParent().getParent();
            if (!isShotInput(audio, shotRoot, "audio.mp3") || !isShotInput(image, shotRoot, "image.png")
                    || request.audioDurationMs() <= 0) {
                throw new MediaCallException("镜头输入路径或时长无效", taskId);
            }
            Path srt = audio.resolveSibling("shot.srt");
            boolean burn = settings.burnSubtitles() && storage.isAvailable(storage.url(srt));
            Path workdir = burn ? srt.getParent() : destination.getParent();
            Path temporary = storage.temporarySibling(destination, ".mp4");
            try {
                run(renderCommand(request, image, audio, temporary, burn), workdir, "FFmpeg 单镜渲染", taskId);
                var output = probe.probe(temporary, taskId);
                requireStreams(output, taskId);
                long frameMs = Math.ceilDiv(1000L, settings.fps());
                long audioPacketMs = Math.ceilDiv(1_024_000L, settings.audioSampleRate());
                if (Math.abs(output.durationMs() - request.audioDurationMs()) > Math.max(frameMs, audioPacketMs)) {
                    throw new MediaCallException("镜头视频时长与音频不一致", taskId);
                }
                storage.publish(temporary, destination);
            } finally {
                Files.deleteIfExists(temporary);
            }
            return new ShotRenderResult(storage.url(destination), taskId, elapsed(started));
        } catch (IOException | IllegalArgumentException exception) {
            throw new MediaCallException("镜头媒体文件无法读取或保存", taskId);
        }
    }

    private boolean isShotInput(Path input, Path shotRoot, String name) {
        return input.getFileName().toString().equals(name)
                && (input.startsWith(shotRoot) || input.startsWith(storage.root().resolve("cache")));
    }

    @Override
    public ConcatResult concatShots(List<String> shotVideoUrls, Long projectId) {
        long started = System.nanoTime();
        String taskId = "ffmpeg-concat-" + projectId + "-" + UUID.randomUUID();
        return withConcatInputs(shotVideoUrls, projectId, taskId, (scratch, videos, list, reference) -> {
            Path output = scratch.resolve("copy.mp4");
            run(copyCommand(list, output), scratch, "FFmpeg 流复制拼接", taskId);
            var result = probe.probe(output, taskId);
            requireSameStreams(reference, result, taskId);
            Path destination = storage.finalFile(projectId);
            storage.publish(output, destination);
            return new ConcatResult(storage.url(destination), result.durationMs(), taskId, elapsed(started));
        });
    }

    public ConcatBenchmark benchmarkConcat(long projectId, List<String> shotVideoUrls) {
        String taskId = "ffmpeg-benchmark-" + projectId + "-" + UUID.randomUUID();
        return withConcatInputs(shotVideoUrls, projectId, taskId, (scratch, videos, list, reference) -> {
            Path copied = scratch.resolve("copy.mp4");
            Path encoded = scratch.resolve("encoded.mp4");
            long started = System.nanoTime();
            run(copyCommand(list, copied), scratch, "FFmpeg 流复制拼接基准", taskId);
            long copyNs = System.nanoTime() - started;
            started = System.nanoTime();
            run(encodeConcatCommand(videos, encoded), scratch, "FFmpeg 重编码拼接基准", taskId);
            long encodeNs = System.nanoTime() - started;
            requireSameStreams(reference, probe.probe(copied, taskId), taskId);
            requireStreams(probe.probe(encoded, taskId), taskId);
            return new ConcatBenchmark(TimeUnit.NANOSECONDS.toMillis(copyNs), TimeUnit.NANOSECONDS.toMillis(encodeNs),
                    (double) encodeNs / copyNs);
        });
    }

    List<String> renderCommand(ShotRenderRequest request, Path image, Path audio, Path output, boolean burn) {
        long frames = Math.max(1, Math.ceilDiv(request.audioDurationMs() * settings.fps(), 1000) - 1);
        String filter = "scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1"
                .formatted(settings.width(), settings.height(), settings.width(), settings.height());
        String centerX = "iw/2-iw/zoom/2";
        String centerY = "ih/2-ih/zoom/2";
        String progress = "on/" + frames;
        String motion = switch (Objects.requireNonNullElse(request.cameraMotion(), "")) {
            case "zoom_in" -> zoomPan("1+0.08*" + progress, centerX, centerY);
            case "zoom_out" -> zoomPan("1.08-0.08*" + progress, centerX, centerY);
            case "pan_left" -> zoomPan("1.08", "(iw-iw/zoom)*(1-" + progress + ")", centerY);
            default -> "";
        };
        filter += motion;
        if (burn) {
            filter += ",subtitles=shot.srt:force_style='FontName=" + settings.subtitleFont() + ",FontSize=18'";
        }
        var command = commandStart();
        command.addAll(List.of("-filter_threads", "1", "-loop", "1", "-framerate", Integer.toString(settings.fps()),
                "-i", image.toString(), "-i", audio.toString(), "-map", "0:v:0", "-map", "1:a:0",
                "-vf", filter, "-af", "apad", "-t", seconds(request.audioDurationMs())));
        command.addAll(encodingOptions());
        command.addAll(List.of("-movflags", "+faststart", output.toString()));
        return command;
    }

    List<String> copyCommand(Path list, Path output) {
        var command = commandStart();
        command.addAll(List.of("-f", "concat", "-safe", "0", "-i", list.toString(), "-map", "0:v:0", "-map", "0:a:0",
                "-c", "copy", "-video_track_timescale", Integer.toString(settings.videoTrackTimescale()),
                "-movflags", "+faststart", output.toString()));
        return command;
    }

    private List<String> encodeConcatCommand(List<Path> videos, Path output) {
        var command = commandStart();
        var entries = new StringBuilder();
        for (int index = 0; index < videos.size(); index++) {
            command.addAll(List.of("-i", videos.get(index).toString()));
            entries.append('[').append(index).append(":v:0][").append(index).append(":a:0]");
        }
        command.addAll(List.of("-filter_complex", entries + "concat=n=" + videos.size() + ":v=1:a=1[v][a]",
                "-map", "[v]", "-map", "[a]"));
        command.addAll(encodingOptions());
        command.addAll(List.of("-movflags", "+faststart", output.toString()));
        return command;
    }

    static String concatEntry(Path file) {
        return "file '" + file.toAbsolutePath().toString().replace('\\', '/').replace("'", "'\\''") + "'\n";
    }

    private <T> T withConcatInputs(List<String> urls, long projectId, String taskId, ConcatAction<T> action) {
        if (urls.isEmpty()) {
            throw new MediaCallException("拼接需要至少一个镜头", taskId);
        }
        try {
            Path project = storage.finalFile(projectId).getParent();
            List<Path> videos = urls.stream().map(storage::resolve).toList();
            if (videos.stream().anyMatch(path -> !path.startsWith(project.resolve("shots"))
                    || !path.getFileName().toString().equals("shot.mp4"))) {
                throw new MediaCallException("拼接输入必须是该项目的镜头视频", taskId);
            }
            MediaProbeService.ProbeResult reference = null;
            var contents = new StringBuilder();
            for (Path video : videos) {
                var result = probe.probe(video, taskId);
                requireStreams(result, taskId);
                if (reference == null) {
                    reference = result;
                } else {
                    requireSameStreams(reference, result, taskId);
                }
                // Align the next clip to the video frame grid, independent of AAC padding and container duration.
                String duration = BigDecimal.valueOf(result.videoDurationTicks())
                        .divide(BigDecimal.valueOf(settings.videoTrackTimescale()), 6, RoundingMode.HALF_UP).toPlainString();
                contents.append(concatEntry(video)).append("duration ").append(duration).append('\n');
            }
            Path scratch = Files.createTempDirectory(project, ".concat-");
            Path list = scratch.resolve("concat_list.txt");
            try {
                Files.writeString(list, contents);
                return action.run(scratch, videos, list, reference);
            } finally {
                Files.deleteIfExists(list);
                Files.deleteIfExists(scratch.resolve("copy.mp4"));
                Files.deleteIfExists(scratch.resolve("encoded.mp4"));
                Files.deleteIfExists(scratch);
            }
        } catch (IOException | IllegalArgumentException exception) {
            throw new MediaCallException("拼接媒体文件无法读取或保存", taskId);
        }
    }

    private void requireStreams(MediaProbeService.ProbeResult result, String taskId) {
        var video = result.video();
        var audio = result.audio();
        String expectedVideoCodec = switch (settings.videoCodec()) {
            case "libx264" -> "h264";
            case "libx265" -> "hevc";
            default -> settings.videoCodec();
        };
        if (video == null || !expectedVideoCodec.equals(video.codec()) || video.width() != settings.width()
                || video.height() != settings.height() || !settings.pixelFormat().equals(video.pixelFormat())
                || !(settings.fps() + "/1").equals(video.fps()) || !("1/" + settings.videoTrackTimescale()).equals(video.timeBase())
                || result.videoDurationTicks() <= 0
                || audio == null || !settings.audioCodec().equals(audio.codec())
                || audio.sampleRate() != settings.audioSampleRate() || audio.channels() != settings.audioChannels()) {
            throw new MediaCallException("媒体流参数与固定输出规格不一致", taskId);
        }
    }

    private static void requireSameStreams(MediaProbeService.ProbeResult reference, MediaProbeService.ProbeResult other,
                                           String taskId) {
        if (!reference.video().equals(other.video()) || !reference.audio().equals(other.audio())) {
            throw new MediaCallException("拼接流参数不一致，预期 " + reference.video() + " / " + reference.audio()
                    + "，实际 " + other.video() + " / " + other.audio(), taskId);
        }
    }

    private String zoomPan(String zoom, String x, String y) {
        return ",zoompan=z=%s:x=%s:y=%s:d=1:s=%dx%d:fps=%d".formatted(zoom, x, y,
                settings.width(), settings.height(), settings.fps());
    }

    private ArrayList<String> commandStart() {
        return new ArrayList<>(List.of(MediaProcessRunner.executable(settings.ffmpegPath()), "-hide_banner", "-loglevel",
                "error", "-nostdin", "-y"));
    }

    private List<String> encodingOptions() {
        return List.of("-c:v", settings.videoCodec(), "-pix_fmt", settings.pixelFormat(),
                "-r", Integer.toString(settings.fps()), "-video_track_timescale", Integer.toString(settings.videoTrackTimescale()),
                "-c:a", settings.audioCodec(), "-ar", Integer.toString(settings.audioSampleRate()),
                "-ac", Integer.toString(settings.audioChannels()), "-b:a", settings.audioBitrate());
    }

    private void run(List<String> command, Path directory, String operation, String taskId) {
        try {
            renderSlots.acquire();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new MediaCallException(operation + " 已中断", taskId);
        }
        try {
            processes.run(command, directory, Duration.ofSeconds(settings.timeoutSeconds()), operation, taskId);
        } finally {
            renderSlots.release();
        }
    }

    private static String seconds(long milliseconds) {
        return String.format(Locale.ROOT, "%d.%03d", milliseconds / 1000, milliseconds % 1000);
    }

    private static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    @FunctionalInterface
    private interface ConcatAction<T> {
        T run(Path scratch, List<Path> videos, Path list, MediaProbeService.ProbeResult reference) throws IOException;
    }

    public record ConcatBenchmark(long copyMs, long reencodeMs, double speedup) {
    }
}
