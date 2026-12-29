package com.dramaai.async;

import com.dramaai.entity.StoryShot;
import com.dramaai.entity.StoryProject;
import com.dramaai.enums.ProjectStatus;
import com.dramaai.enums.StepType;
import com.dramaai.middleware.DistributedLock;
import com.dramaai.service.ProjectService;
import com.dramaai.workflow.GenerationWorkflow;
import com.dramaai.workflow.GenerationWorkflow.PreparedStep;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;

@Service
@ConditionalOnProperty(name = "dramaai.async.enabled", havingValue = "true")
public class AsyncGeneration {
    public record Accepted(String taskId) {
    }

    enum Delivery {
        ACK, RETRY, DEAD_LETTER
    }

    private final GenerationTaskStore store;
    private final ProjectService projects;
    private final GenerationWorkflow workflow;
    private final ObjectProvider<DistributedLock> locks;
    private final int maxRetries;
    private final java.util.concurrent.ExecutorService io = Executors.newVirtualThreadPerTaskExecutor();

    AsyncGeneration(GenerationTaskStore store, ProjectService projects, GenerationWorkflow workflow,
                    ObjectProvider<DistributedLock> locks,
                    @Value("${dramaai.async.max-retries}") int maxRetries) {
        if (maxRetries < 0) {
            throw new IllegalArgumentException("max-retries cannot be negative");
        }
        this.store = store;
        this.projects = projects;
        this.workflow = workflow;
        this.locks = locks;
        this.maxRetries = maxRetries;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Accepted submit(long projectId, Long targetShot) {
        GenerationTask active = store.active(projectId);
        if (active != null) {
            return coalesce(active, targetShot);
        }
        projects.lockProject(projectId);
        active = store.active(projectId);
        if (active != null) {
            return coalesce(active, targetShot);
        }
        List<StoryShot> shots = projects.loadShots(projectId);
        GenerationWorkflow.checkPreconditions(shots);
        List<StoryShot> targets = shots.stream().filter(shot -> targetShot == null || targetShot.equals(shot.getId())).toList();
        if (targets.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目下没有该分镜");
        }
        var steps = new ArrayList<GenerationTask.Step>();
        for (StoryShot target : targets) {
            for (StepType type : GenerationWorkflow.SHOT_STEPS) {
                steps.add(new GenerationTask.Step(target.getId(), type));
            }
        }
        steps.add(new GenerationTask.Step(null, StepType.FFMPEG_CONCAT));
        var task = new GenerationTask(UUID.randomUUID().toString(), projectId, targetShot,
                new GenerationTask.Plan(versions(shots), steps, true), 0, "QUEUED", 0, null);
        store.insert(task);
        workflow.setAsyncProjectStatus(projectId, ProjectStatus.GENERATING);
        return new Accepted(task.id());
    }

    private static Accepted coalesce(GenerationTask active, Long targetShot) {
        if (Objects.equals(active.targetShotId(), targetShot) || active.targetShotId() == null && targetShot != null) {
            return new Accepted(active.id());
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "该项目已有生成任务，请等待完成");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Delivery consume(TaskMessage message, int attempt) {
        GenerationTask task = store.get(message.taskId());
        if (task != null && task.plan().parallel()) {
            return consumeParallel(task, message, attempt, false);
        }
        if (task == null || !task.accepts(message.index())) {
            return completedDelivery(task, message, attempt);
        }
        var project = projects.lockProject(task.projectId());
        task = store.get(message.taskId());
        if (!task.accepts(message.index())) {
            return completedDelivery(task, message, attempt);
        }
        if (task.retryCount() > attempt) {
            return Delivery.RETRY;
        }
        List<StoryShot> shots = projects.loadShots(task.projectId());
        if (!task.plan().versions().equals(versions(shots))) {
            store.failStep(task, "分镜版本已更新，请提交新的生成任务", attempt, true);
            workflow.setAsyncProjectStatus(task.projectId(), ProjectStatus.STORYBOARDING);
            return Delivery.ACK;
        }

        var step = task.plan().steps().get(task.cursor());
        StoryShot target = step.shotId() == null ? null : shots.stream()
                .filter(shot -> step.shotId().equals(shot.getId())).findFirst().orElseThrow();
        DistributedLock lock = locks.getIfAvailable();
        if (lock == null) {
            return render(task, project, shots, target, step, attempt);
        }
        // The project lease covers every shot and the shared final output. MySQL also fences edits.
        var lease = lock.acquire("project:" + task.projectId(), Duration.ZERO);
        if (lease.isEmpty()) {
            return failure(task, "项目渲染锁已被占用", attempt);
        }
        try (var ignored = lease.get()) {
            return render(task, project, shots, target, step, attempt);
        }
    }

    private Delivery render(GenerationTask task, StoryProject project, List<StoryShot> shots,
                            StoryShot target, GenerationTask.Step step, int attempt) {
        String error = workflow.renderAsyncStep(project, shots, target, step.type());
        if (error != null) {
            return failure(task, error, attempt);
        }
        store.completeStep(task);
        return Delivery.ACK;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Delivery infrastructureFailure(TaskMessage message, int attempt) {
        GenerationTask task = store.get(message.taskId());
        if (task != null && task.plan().parallel()) {
            return consumeParallel(task, message, attempt, true);
        }
        if (task == null || !task.accepts(message.index())) {
            return completedDelivery(task, message, attempt);
        }
        projects.lockProject(task.projectId());
        task = store.get(message.taskId());
        if (!task.accepts(message.index())) {
            return completedDelivery(task, message, attempt);
        }
        return task.retryCount() > attempt ? Delivery.RETRY : failure(task, "中间件或存储暂时不可用", attempt);
    }

    private Delivery consumeParallel(GenerationTask task, TaskMessage message, int attempt, boolean infrastructure) {
        GenerationWork work = store.lockWork(message);
        if (work == null || work.messageIndex() != message.index() || "PENDING".equals(work.status())) {
            return Delivery.ACK;
        }
        if (work.terminal()) {
            return "FAILED".equals(work.status()) && work.retryCount() > maxRetries && attempt >= maxRetries
                    ? Delivery.DEAD_LETTER : Delivery.ACK;
        }
        if (store.get(task.id()).terminal()) {
            return Delivery.ACK;
        }
        if (work.retryCount() > attempt) {
            return Delivery.RETRY;
        }

        boolean concat = work.index() == task.concatIndex();
        if (infrastructure) {
            return checkpoint(task, work, attempt, List.of(), "中间件或存储暂时不可用");
        }
        Long shotId = task.plan().steps().get(work.index()).shotId();
        var key = concat ? "project:" + task.projectId() : "shot:" + shotId;
        DistributedLock lock = locks.getIfAvailable();
        Optional<DistributedLock.Lease> lease = lock == null ? Optional.of(() -> {}) : lock.acquire(key, Duration.ZERO);
        if (lease.isEmpty()) {
            return checkpoint(task, work, attempt, List.of(), concat ? "项目渲染锁已被占用" : "分镜渲染锁已被占用");
        }
        try (var ignored = lease.get()) {
            if (concat) {
                return checkpoint(task, work, attempt, List.of(), null);
            }
            List<StoryShot> shots = projects.loadShots(task.projectId());
            if (!task.plan().versions().equals(versions(shots))) {
                return checkpoint(task, work, attempt, List.of(), null);
            }
            var project = projects.requireProject(task.projectId());
            var shot = findShot(shots, shotId);
            var results = work.messageIndex() == work.index()
                    ? workflow.prepareAsyncAssets(project, shot, List.of(StepType.TTS, StepType.IMAGE).stream()
                            .filter(step -> (work.completedMask() & GenerationWork.bit(step)) == 0).toList(), io)
                    : List.of(workflow.prepareAsyncStep(project, shot, StepType.FFMPEG_SHOT));
            return checkpoint(task, work, attempt, results, null);
        }
    }

    private Delivery checkpoint(GenerationTask task, GenerationWork work, int attempt, List<PreparedStep> results,
                                String error) {
        // The work row fences duplicate deliveries even if the Redis lease expires. Hold the project row only
        // for version validation and the commit of shot state, or while producing the shared concat output.
        var project = projects.lockProject(task.projectId());
        if (store.get(task.id()).terminal()) {
            return Delivery.ACK;
        }
        boolean concat = work.index() == task.concatIndex();
        if (!task.plan().versions().equals(versions(projects.loadShotVersions(task.projectId())))) {
            store.summarize(task, store.work(task.id()), "FAILED", "分镜版本已更新，请提交新的生成任务");
            workflow.setAsyncProjectStatus(task.projectId(), ProjectStatus.STORYBOARDING);
            return Delivery.ACK;
        }

        int completed = work.completedMask();
        int failed = 0;
        if (error != null) {
            failed = work.remainingMask(concat);
        } else if (concat) {
            error = workflow.renderAsyncStep(project, projects.loadShots(task.projectId()), null, StepType.FFMPEG_CONCAT);
            completed = error == null ? 1 : 0;
            failed = error == null ? 0 : 1;
        } else {
            var shot = projects.requireShot(task.projectId(), task.plan().steps().get(work.index()).shotId());
            workflow.saveAsyncSteps(shot, results);
            for (var result : results) {
                if (result.error() == null) {
                    completed |= GenerationWork.bit(result.step());
                } else {
                    failed |= GenerationWork.bit(result.step());
                    if (error == null) {
                        error = result.error();
                    }
                }
            }
        }

        boolean exhausted = error != null && attempt >= maxRetries;
        boolean queueVideo = error == null && !concat && completed == GenerationWork.ASSETS_MASK;
        String status = error != null ? exhausted ? "FAILED" : "RETRYING" : queueVideo ? "QUEUED" : "DONE";
        store.updateWork(task.id(), new GenerationWork(work.index(), work.messageIndex() + (queueVideo ? 2 : 0),
                completed, failed, status, error == null ? 0 : attempt + 1, error), queueVideo);
        aggregate(task);
        return exhausted ? Delivery.DEAD_LETTER : error == null ? Delivery.ACK : Delivery.RETRY;
    }

    private void aggregate(GenerationTask task) {
        List<GenerationWork> work = store.work(task.id());
        var concat = work.getLast();
        var shots = work.subList(0, work.size() - 1);
        var terminalError = work.stream().filter(item -> "FAILED".equals(item.status())).findFirst();
        var retry = work.stream().filter(item -> "RETRYING".equals(item.status())).findFirst();
        if (concat.terminal()) {
            if ("FAILED".equals(concat.status())) {
                workflow.setAsyncProjectStatus(task.projectId(), ProjectStatus.FAILED);
            }
            store.summarize(task, work, concat.status(), concat.error());
        } else if (shots.stream().allMatch(GenerationWork::terminal)) {
            if (terminalError.isPresent()) {
                workflow.finishFailedAsync(task.projectId(), projects.loadShots(task.projectId()));
                store.summarize(task, work, "FAILED", terminalError.get().error());
            } else {
                store.queueConcat(task);
                store.summarize(task, work, "RUNNING", null);
            }
        } else {
            store.summarize(task, work, retry.isPresent() ? "RETRYING" : "RUNNING",
                    retry.or(() -> terminalError).map(GenerationWork::error).orElse(null));
        }
    }

    private static StoryShot findShot(List<StoryShot> shots, long shotId) {
        return shots.stream().filter(shot -> shot.getId() == shotId).findFirst().orElseThrow();
    }

    @PreDestroy
    void close() {
        io.shutdownNow();
    }

    private Delivery failure(GenerationTask task, String error, int attempt) {
        boolean exhausted = attempt >= maxRetries;
        store.failStep(task, error, attempt + 1, exhausted);
        workflow.setAsyncProjectStatus(task.projectId(), exhausted ? ProjectStatus.FAILED : ProjectStatus.GENERATING);
        return exhausted ? Delivery.DEAD_LETTER : Delivery.RETRY;
    }

    private Delivery completedDelivery(GenerationTask task, TaskMessage message, int attempt) {
        // Repeat send-back if the terminal transaction committed before the consumer could acknowledge it.
        return task != null && task.cursor() == message.index() && "FAILED".equals(task.status())
                && task.retryCount() > maxRetries && attempt >= maxRetries ? Delivery.DEAD_LETTER : Delivery.ACK;
    }

    private static List<GenerationTask.ShotVersion> versions(List<StoryShot> shots) {
        return shots.stream().map(shot -> new GenerationTask.ShotVersion(shot.getId(), shot.getVersion())).toList();
    }
}
