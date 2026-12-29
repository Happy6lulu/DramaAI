package com.dramaai.async;

import com.dramaai.dto.Result;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api/projects/{projectId}/progress")
@ConditionalOnProperty(name = "dramaai.async.enabled", havingValue = "true")
class GenerationProgressController {
    private final GenerationTaskStore store;
    private final ScheduledExecutorService streams = Executors.newScheduledThreadPool(2,
            Thread.ofPlatform().daemon().name("generation-progress-", 0).factory());
    private final ConcurrentHashMap<StreamKey, Snapshot> snapshots = new ConcurrentHashMap<>();

    GenerationProgressController(GenerationTaskStore store) {
        this.store = store;
    }

    @GetMapping
    Result<GenerationTask.Progress> get(@PathVariable long projectId, @RequestParam String taskId) {
        return Result.success(find(new StreamKey(projectId, taskId)));
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<SseEmitter> stream(@PathVariable long projectId, @RequestParam String taskId) {
        var key = new StreamKey(projectId, taskId);
        var snapshot = snapshots.compute(key, (ignored, existing) -> {
            var value = existing == null ? new Snapshot(key, find(key)) : existing;
            value.subscribers++;
            return value;
        });
        SseEmitter emitter = new SseEmitter(120_000L);
        var connection = new Connection(snapshot, emitter);
        var job = streams.scheduleWithFixedDelay(connection::send, 0, 400, TimeUnit.MILLISECONDS);
        var released = new AtomicBoolean();
        Runnable release = () -> {
            job.cancel(false);
            if (released.compareAndSet(false, true)) {
                snapshots.computeIfPresent(key, (ignored, value) -> --value.subscribers == 0 ? null : value);
            }
        };
        emitter.onCompletion(release);
        emitter.onTimeout(() -> {
            release.run();
            emitter.complete();
        });
        emitter.onError(error -> release.run());
        return ResponseEntity.ok().header("Cache-Control", "no-cache").header("X-Accel-Buffering", "no").body(emitter);
    }

    private GenerationTask.Progress find(StreamKey key) {
        var progress = store.progress(key.projectId(), key.taskId());
        if (progress == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "生成任务不存在");
        }
        return progress;
    }

    @PreDestroy
    void close() {
        streams.shutdownNow();
    }

    static SseEmitter.SseEventBuilder event(GenerationTask.Progress progress) {
        return SseEmitter.event().name("progress").reconnectTime(1500).data(progress, MediaType.APPLICATION_JSON);
    }

    private record StreamKey(long projectId, String taskId) {
    }

    private final class Snapshot {
        private final StreamKey key;
        private GenerationTask.Progress progress;
        private long sampledAt = System.nanoTime();
        private int subscribers;

        private Snapshot(StreamKey key, GenerationTask.Progress progress) {
            this.key = key;
            this.progress = progress;
        }

        private synchronized GenerationTask.Progress latest() {
            if (!progress.terminal() && System.nanoTime() - sampledAt >= TimeUnit.SECONDS.toNanos(1)) {
                progress = find(key);
                sampledAt = System.nanoTime();
            }
            return progress;
        }
    }

    private final class Connection {
        private final Snapshot snapshot;
        private final SseEmitter emitter;
        private GenerationTask.Progress previous;
        private long lastSent = System.nanoTime();
        private boolean closed;

        private Connection(Snapshot snapshot, SseEmitter emitter) {
            this.snapshot = snapshot;
            this.emitter = emitter;
        }

        private void send() {
            if (closed) {
                return;
            }
            try {
                var progress = snapshot.latest();
                if (!progress.equals(previous)) {
                    emitter.send(event(progress));
                    previous = progress;
                    lastSent = System.nanoTime();
                } else if (System.nanoTime() - lastSent >= TimeUnit.SECONDS.toNanos(10)) {
                    emitter.send(SseEmitter.event().comment("heartbeat"));
                    lastSent = System.nanoTime();
                }
                if (progress.terminal()) {
                    closed = true;
                    emitter.complete();
                }
            } catch (IOException | RuntimeException exception) {
                closed = true;
                emitter.completeWithError(exception);
            }
        }
    }
}
