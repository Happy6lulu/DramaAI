package com.dramaai.media;

import com.dramaai.enums.StepType;
import com.dramaai.llm.StoryboardText;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Component
@ConditionalOnProperty(name = "dramaai.media.provider", havingValue = "mock", matchIfMissing = true)
public class MockMediaClient implements TtsClient, ImageClient, ShotVideoComposer {
    private final int faultShotIndex;
    private final StepType faultStep;
    private final String faultMode;
    private final Set<Long> failedShots = ConcurrentHashMap.newKeySet();

    public MockMediaClient(@Value("${dramaai.media.mock.fault-shot-index:2}") int faultShotIndex,
                           @Value("${dramaai.media.mock.fault-step:IMAGE}") StepType faultStep,
                           @Value("${dramaai.media.mock.fault-mode:none}") String faultMode) {
        if (!Set.of("none", "once", "always").contains(faultMode)) {
            throw new IllegalArgumentException("Mock media fault-mode must be none, once, or always");
        }
        if (!Set.of(StepType.TTS, StepType.IMAGE, StepType.FFMPEG_SHOT).contains(faultStep)) {
            throw new IllegalArgumentException("Mock media fault-step must be TTS, IMAGE, or FFMPEG_SHOT");
        }
        this.faultShotIndex = faultShotIndex;
        this.faultStep = faultStep;
        this.faultMode = faultMode;
    }

    @Override
    public AudioClip synthesize(ShotMediaContext shot, String narrationText) {
        long started = System.nanoTime();
        String taskId = taskId(shot, StepType.TTS);
        failIfConfigured(shot, StepType.TTS, taskId);
        long duration = Math.max(1000L, StoryboardText.trim(narrationText).length() * 180L);
        return new AudioClip(shotUrl(shot) + "/audio.mp3", duration, taskId, elapsedMs(started));
    }

    @Override
    public ImageAsset generate(ShotMediaContext shot, String anchoredPrompt) {
        long started = System.nanoTime();
        String taskId = taskId(shot, StepType.IMAGE);
        failIfConfigured(shot, StepType.IMAGE, taskId);
        return new ImageAsset(shotUrl(shot) + "/image.png", taskId, elapsedMs(started));
    }

    @Override
    public ShotRenderResult renderShot(ShotRenderRequest request) {
        long started = System.nanoTime();
        var shot = request.shot();
        String taskId = taskId(shot, StepType.FFMPEG_SHOT);
        failIfConfigured(shot, StepType.FFMPEG_SHOT, taskId);
        // Keep the mock duration with the render so a later process can concatenate reused shots.
        String url = shotUrl(shot) + "/video.mp4?duration_ms=" + request.audioDurationMs();
        return new ShotRenderResult(url, taskId, elapsedMs(started));
    }

    @Override
    public boolean canReuse(String url) {
        return url != null && url.startsWith("mock://");
    }

    @Override
    public ConcatResult concatShots(List<String> shotVideoUrls, Long projectId) {
        long started = System.nanoTime();
        long duration = shotVideoUrls.stream().map(URI::create).map(URI::getQuery)
                .mapToLong(query -> Long.parseLong(query.substring("duration_ms=".length()))).sum();
        String version = UUID.nameUUIDFromBytes(String.join("\n", shotVideoUrls).getBytes(StandardCharsets.UTF_8)).toString();
        return new ConcatResult("mock://projects/" + projectId + "/final/" + version + ".mp4",
                duration, "mock-concat-" + projectId + "-" + version, elapsedMs(started));
    }

    private void failIfConfigured(ShotMediaContext shot, StepType step, String taskId) {
        if (shot.shotIndex() == faultShotIndex && step == faultStep
                && ("always".equals(faultMode) || "once".equals(faultMode) && failedShots.add(shot.shotId()))) {
            throw new MediaCallException("模拟第 %d 镜 %s 失败".formatted(shot.shotIndex(), step), taskId);
        }
    }

    private static String shotUrl(ShotMediaContext shot) {
        return "mock://projects/%d/shots/%d/v%d".formatted(shot.projectId(), shot.shotId(), shot.version());
    }

    private static String taskId(ShotMediaContext shot, StepType step) {
        return "mock-%d-%d-v%d-%s".formatted(shot.projectId(), shot.shotId(), shot.version(), step);
    }

    private static long elapsedMs(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
