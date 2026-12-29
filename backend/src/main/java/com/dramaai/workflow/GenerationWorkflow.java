package com.dramaai.workflow;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dramaai.dto.GenerationResponse;
import com.dramaai.dto.GenerationResponse.FailedShot;
import com.dramaai.entity.GenTaskLog;
import com.dramaai.entity.StoryProject;
import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ProjectStatus;
import com.dramaai.enums.ShotStatus;
import com.dramaai.enums.StepType;
import com.dramaai.llm.PromptAnchorBuilder;
import com.dramaai.media.ImageClient;
import com.dramaai.media.MediaArtifactCache;
import com.dramaai.media.MediaArtifactCache.Artifact;
import com.dramaai.media.MediaArtifactCache.Lookup;
import com.dramaai.media.MediaCallException;
import com.dramaai.media.ShotMediaContext;
import com.dramaai.media.ShotVideoComposer;
import com.dramaai.media.ShotVideoComposer.ConcatResult;
import com.dramaai.media.ShotVideoComposer.ShotRenderRequest;
import com.dramaai.media.TtsClient;
import com.dramaai.mapper.GenTaskLogMapper;
import com.dramaai.mapper.StoryProjectMapper;
import com.dramaai.mapper.StoryShotMapper;
import com.dramaai.service.ProjectService;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class GenerationWorkflow {
    public static final List<StepType> SHOT_STEPS = List.of(StepType.TTS, StepType.IMAGE, StepType.FFMPEG_SHOT);
    private static final String DONE = "DONE";
    private static final String FAILED = "FAILED";

    private final ProjectService projects;
    private final StoryProjectMapper projectMapper;
    private final StoryShotMapper shotMapper;
    private final GenTaskLogMapper logMapper;
    private final TtsClient tts;
    private final ImageClient images;
    private final ShotVideoComposer composer;
    private final PromptAnchorBuilder anchors;
    private MediaArtifactCache cache;

    @Autowired(required = false)
    void setCache(MediaArtifactCache cache) {
        this.cache = cache;
    }

    @Transactional
    public GenerationResponse generateVideo(long projectId) {
        StoryProject project = projects.lockProject(projectId);
        List<StoryShot> shots = projects.loadShots(projectId);
        return generate(project, shots, shots);
    }

    @Transactional
    public GenerationResponse retryShot(long projectId, long shotId) {
        StoryProject project = projects.lockProject(projectId);
        List<StoryShot> shots = projects.loadShots(projectId);
        StoryShot target = shots.stream().filter(shot -> shot.getId() == shotId).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "项目下没有该分镜"));
        return generate(project, shots, List.of(target));
    }

    private GenerationResponse generate(StoryProject project, List<StoryShot> shots, List<StoryShot> targets) {
        checkPreconditions(shots);
        long projectId = project.getId();
        projectMapper.update(null, projectUpdate(projectId).set(StoryProject::getStatus, ProjectStatus.GENERATING));
        var run = new Run(projectId);
        for (StoryShot shot : targets) {
            generateShot(project, shot, run);
        }

        if (shots.stream().anyMatch(shot -> shot.getStatus() == ShotStatus.FAILED)) {
            // Completed shots remain reusable even when another shot failed.
            markShotsDone(targets);
            return finish(run, ProjectStatus.FAILED, null, 0);
        }
        if (shots.stream().anyMatch(shot -> !hasReadyVideo(shot))) {
            return finish(run, ProjectStatus.STORYBOARDING, null, 0);
        }
        return concat(project, shots, run);
    }

    private void generateShot(StoryProject project, StoryShot shot, Run run) {
        for (StepType step : SHOT_STEPS) {
            if (!generateStep(project, shot, step, run)) {
                return;
            }
        }
    }

    private boolean generateStep(StoryProject project, StoryShot shot, StepType step, Run run) {
        return applyStep(shot, prepareAsyncStep(project, shot, step), run);
    }

    public record PreparedStep(StepType step, Lookup lookup, String error, String taskId, long costMs) {
    }

    public PreparedStep prepareAsyncStep(StoryProject project, StoryShot shot, StepType step) {
        if (hasArtifact(shot, step)) {
            return new PreparedStep(step, null, null, null, 0);
        }
        long started = System.nanoTime();
        try {
            var lookup = callProvider(project, shot, step);
            return new PreparedStep(step, lookup, null, null, 0);
        } catch (RuntimeException exception) {
            var failure = failureOf(exception);
            return new PreparedStep(step, null, failure.message(), failure.taskId(), elapsedMs(started));
        }
    }

    public List<PreparedStep> prepareAsyncAssets(StoryProject project, StoryShot shot, List<StepType> steps,
                                                 Executor io) {
        var pending = steps.stream().map(step ->
                CompletableFuture.supplyAsync(() -> prepareAsyncStep(project, shot, step), io)).toList();
        CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new)).join();
        return pending.stream().map(CompletableFuture::join).toList();
    }

    public void saveAsyncSteps(StoryShot shot, List<PreparedStep> results) {
        var run = new Run(shot.getProjectId());
        for (var result : results) {
            applyStep(shot, result, run);
        }
        if (!run.failedShots.isEmpty()) {
            updateStatus(shot, ShotStatus.FAILED);
        }
        if (run.rendered) {
            clearAsyncFinalVideo(run.projectId);
        }
    }

    public void finishFailedAsync(long projectId, List<StoryShot> shots) {
        markShotsDone(shots);
        finish(new Run(projectId), ProjectStatus.FAILED, null, 0);
    }

    private boolean applyStep(StoryShot shot, PreparedStep result, Run run) {
        StepType step = result.step();
        if (result.error() != null) {
            updateStatus(shot, ShotStatus.FAILED);
            run.failedShots.add(new FailedShot(shot.getId().toString(), shot.getShotIndex(), step,
                    result.taskId(), result.error()));
            log(run, shot.getId(), step, false, FAILED, result.taskId(), result.costMs(), result.error());
            return false;
        }
        Lookup lookup = result.lookup();
        if (lookup == null) {
            advanceReusedShot(shot);
            log(run, shot.getId(), step, true, DONE, null, 0, null);
            return true;
        }

        Artifact artifact = lookup.artifact();
        saveArtifact(shot, step, artifact);
        run.rendered |= step == StepType.FFMPEG_SHOT;
        log(run, shot.getId(), step, lookup.reused(), DONE, lookup.reused() ? null : artifact.taskId(),
                lookup.reused() ? 0 : artifact.costMs(), null);
        return true;
    }

    public String renderAsyncStep(StoryProject project, List<StoryShot> shots, StoryShot target, StepType step) {
        var run = new Run(project.getId());
        if (step == StepType.FFMPEG_CONCAT) {
            if (shots.stream().allMatch(this::hasReadyVideo)) {
                concat(project, shots, run);
            } else {
                markShotsDone(shots);
                var status = shots.stream().anyMatch(shot -> shot.getStatus() == ShotStatus.FAILED)
                        ? ProjectStatus.FAILED : ProjectStatus.STORYBOARDING;
                finish(run, status, null, 0);
            }
            return run.concatError;
        }
        if (!generateStep(project, target, step, run)) {
            return run.failedShots.getFirst().errorMsg();
        }
        if (run.rendered) {
            clearAsyncFinalVideo(project.getId());
        }
        return null;
    }

    private void clearAsyncFinalVideo(long projectId) {
        projectMapper.update(null, projectUpdate(projectId).set(StoryProject::getFinalVideoUrl, null)
                .set(StoryProject::getTotalDurationMs, 0));
    }

    public void setAsyncProjectStatus(long projectId, ProjectStatus status) {
        projectMapper.update(null, projectUpdate(projectId).set(StoryProject::getStatus, status));
    }

    private Lookup callProvider(StoryProject project, StoryShot shot, StepType step) {
        var context = new ShotMediaContext(project.getId(), shot.getId(), shot.getShotIndex(), shot.getVersion());
        return switch (step) {
            case TTS -> cached("tts", shot.getNarrationText(), () -> {
                var clip = tts.synthesize(context, shot.getNarrationText());
                return new Artifact(clip.assetUrl(), clip.durationMs(), clip.externalTaskId(), clip.costMs(), clip.subtitles());
            });
            case IMAGE -> {
                String prompt = anchors.build(project.getStyleAnchor(), project.getCharacterAnchor(), shot.getImagePrompt());
                yield cached("image", prompt, () -> {
                    var image = images.generate(context, prompt);
                    return new Artifact(image.assetUrl(), 0, image.externalTaskId(), image.costMs(), List.of());
                });
            }
            case FFMPEG_SHOT -> {
                var result = composer.renderShot(new ShotRenderRequest(context, shot.getAudioUrl(),
                        shot.getAudioDurationMs(), shot.getImageUrl(), shot.getCameraMotion()));
                yield new Lookup(new Artifact(result.videoUrl(), 0, result.externalTaskId(), result.costMs(), List.of()), false);
            }
            default -> throw new IllegalArgumentException("Unexpected shot step " + step);
        };
    }

    private Lookup cached(String operation, String text, java.util.function.Supplier<Artifact> generate) {
        return cache == null ? new Lookup(generate.get(), false) : cache.getOrGenerate(operation, text, generate);
    }

    private void saveArtifact(StoryShot shot, StepType step, Artifact artifact) {
        var update = shotUpdate(shot);
        if (step != StepType.FFMPEG_SHOT && shot.getVideoUrl() != null) {
            update.set(StoryShot::getVideoUrl, null);
            shot.setVideoUrl(null);
        }
        ShotStatus next = switch (step) {
            case TTS -> {
                var subtitles = JsonNodeFactory.instance.arrayNode();
                for (var cue : artifact.subtitles()) {
                    subtitles.addObject().put("text", cue.text()).put("startMs", cue.startMs()).put("endMs", cue.endMs());
                }
                update.set(StoryShot::getAudioUrl, artifact.url())
                        .set(StoryShot::getAudioDurationMs, artifact.durationMs())
                        .set(StoryShot::getSubtitleJson, subtitles.toString());
                shot.setAudioUrl(artifact.url());
                shot.setAudioDurationMs(artifact.durationMs());
                shot.setSubtitleJson(subtitles);
                yield ShotStatus.AUDIO_DONE;
            }
            case IMAGE -> {
                update.set(StoryShot::getImageUrl, artifact.url());
                shot.setImageUrl(artifact.url());
                yield ShotStatus.IMAGE_DONE;
            }
            case FFMPEG_SHOT -> {
                update.set(StoryShot::getVideoUrl, artifact.url());
                shot.setVideoUrl(artifact.url());
                yield ShotStatus.VIDEO_DONE;
            }
            default -> throw new IllegalArgumentException("Unexpected shot step " + step);
        };
        updateShot(shot, update, next);
    }

    private void advanceReusedShot(StoryShot shot) {
        if (shot.getStatus() == ShotStatus.DONE && hasReadyVideo(shot)) {
            return;
        }
        ShotStatus next = ShotStatus.PENDING;
        if (hasArtifact(shot, StepType.TTS)) {
            next = ShotStatus.AUDIO_DONE;
            if (hasArtifact(shot, StepType.IMAGE)) {
                next = hasArtifact(shot, StepType.FFMPEG_SHOT) ? ShotStatus.VIDEO_DONE : ShotStatus.IMAGE_DONE;
            }
        }
        updateStatus(shot, next);
    }

    private GenerationResponse concat(StoryProject project, List<StoryShot> shots, Run run) {
        String finalUrl = project.getFinalVideoUrl();
        long duration = project.getTotalDurationMs();
        if (composer.canReuse(finalUrl) && !run.rendered) {
            log(run, null, StepType.FFMPEG_CONCAT, true, DONE, null, 0, null);
        } else {
            long started = System.nanoTime();
            ConcatResult result;
            try {
                result = composer.concatShots(shots.stream().map(StoryShot::getVideoUrl).toList(), project.getId());
            } catch (RuntimeException exception) {
                var failure = failureOf(exception);
                run.concatError = failure.message();
                log(run, null, StepType.FFMPEG_CONCAT, false, FAILED, failure.taskId(), elapsedMs(started),
                        failure.message());
                return finish(run, ProjectStatus.FAILED, null, 0);
            }
            finalUrl = result.finalVideoUrl();
            duration = result.totalDurationMs();
            log(run, null, StepType.FFMPEG_CONCAT, false, DONE, result.externalTaskId(), result.costMs(), null);
        }
        markShotsDone(shots);
        return finish(run, ProjectStatus.DONE, finalUrl, duration);
    }

    public static void checkPreconditions(List<StoryShot> shots) {
        if (shots.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "项目没有分镜");
        }
        var invalidIds = shots.stream().filter(shot -> shot.getStatus() == ShotStatus.VALIDATION_ERROR)
                .map(StoryShot::getId).toList();
        if (!invalidIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "分镜校验未通过，镜头 ID " + invalidIds);
        }
    }

    private boolean hasArtifact(StoryShot shot, StepType step) {
        return switch (step) {
            case TTS -> shot.getAudioDurationMs() != null && composer.canReuse(shot.getAudioUrl());
            case IMAGE -> composer.canReuse(shot.getImageUrl());
            case FFMPEG_SHOT -> composer.canReuse(shot.getVideoUrl());
            default -> throw new IllegalArgumentException("Unexpected shot step " + step);
        };
    }

    private boolean hasReadyVideo(StoryShot shot) {
        return hasArtifact(shot, StepType.TTS) && hasArtifact(shot, StepType.IMAGE)
                && hasArtifact(shot, StepType.FFMPEG_SHOT);
    }

    private void markShotsDone(List<StoryShot> shots) {
        shots.stream().filter(shot -> shot.getStatus() == ShotStatus.VIDEO_DONE)
                .forEach(shot -> updateStatus(shot, ShotStatus.DONE));
    }

    private void updateStatus(StoryShot shot, ShotStatus next) {
        if (shot.getStatus() != next) {
            updateShot(shot, shotUpdate(shot), next);
        }
    }

    private void updateShot(StoryShot shot, LambdaUpdateWrapper<StoryShot> update, ShotStatus next) {
        int updated = shotMapper.update(null, update.set(StoryShot::getStatus, next));
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "分镜版本已更新，请重新生成");
        }
        shot.setStatus(next);
    }

    private static LambdaUpdateWrapper<StoryShot> shotUpdate(StoryShot shot) {
        return Wrappers.<StoryShot>lambdaUpdate().eq(StoryShot::getProjectId, shot.getProjectId())
                .eq(StoryShot::getId, shot.getId()).eq(StoryShot::getVersion, shot.getVersion());
    }

    private GenerationResponse finish(Run run, ProjectStatus status, String finalUrl, long duration) {
        projectMapper.update(null, projectUpdate(run.projectId).set(StoryProject::getStatus, status)
                .set(StoryProject::getFinalVideoUrl, finalUrl).set(StoryProject::getTotalDurationMs, duration));
        return new GenerationResponse(status, duration, finalUrl, run.executed, run.reused,
                List.copyOf(run.failedShots), run.concatError);
    }

    private static LambdaUpdateWrapper<StoryProject> projectUpdate(long projectId) {
        return Wrappers.<StoryProject>lambdaUpdate().eq(StoryProject::getId, projectId);
    }

    private void log(Run run, Long shotId, StepType step, boolean reused, String status,
                     String taskId, long costMs, String message) {
        var log = new GenTaskLog();
        log.setProjectId(run.projectId);
        log.setShotId(shotId);
        log.setStepType(step);
        log.setIsReused(reused);
        log.setStatus(status);
        log.setExternalTaskId(taskId);
        log.setCostMs(costMs);
        log.setErrorMsg(message);
        logMapper.insert(log);
        if (reused) {
            run.reused++;
        } else {
            run.executed++;
        }
    }

    private static Failure failureOf(RuntimeException exception) {
        String taskId = exception instanceof MediaCallException media ? media.getExternalTaskId() : null;
        String message = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
        return new Failure(taskId, message);
    }

    private static long elapsedMs(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private record Failure(String taskId, String message) {
    }

    private static class Run {
        private final long projectId;
        private final List<FailedShot> failedShots = new ArrayList<>();
        private int executed;
        private int reused;
        private boolean rendered;
        private String concatError;

        private Run(long projectId) {
            this.projectId = projectId;
        }
    }
}
