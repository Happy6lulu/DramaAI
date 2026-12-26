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
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/projects/{projectId}/progress")
@ConditionalOnProperty(name = "dramaai.async.enabled", havingValue = "true")
class GenerationProgressController {
    private final GenerationTaskStore store;
    private final ScheduledExecutorService streams = Executors.newScheduledThreadPool(2,
            Thread.ofVirtual().name("generation-progress-", 0).factory());

    GenerationProgressController(GenerationTaskStore store) {
        this.store = store;
    }

    @GetMapping
    Result<GenerationTask.Progress> get(@PathVariable long projectId, @RequestParam String taskId) {
        return Result.success(find(projectId, taskId).progress());
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<SseEmitter> stream(@PathVariable long projectId, @RequestParam String taskId) {
        find(projectId, taskId);
        SseEmitter emitter = new SseEmitter(120_000L);
        var connection = new Connection(projectId, taskId, emitter);
        var job = streams.scheduleWithFixedDelay(connection::send, 0, 400, TimeUnit.MILLISECONDS);
        emitter.onCompletion(() -> job.cancel(false));
        emitter.onTimeout(() -> {
            job.cancel(false);
            emitter.complete();
        });
        emitter.onError(error -> job.cancel(false));
        return ResponseEntity.ok().header("Cache-Control", "no-cache").header("X-Accel-Buffering", "no").body(emitter);
    }

    private GenerationTask find(long projectId, String taskId) {
        GenerationTask task = store.get(taskId);
        if (task == null || task.projectId() != projectId) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "生成任务不存在");
        }
        return task;
    }

    @PreDestroy
    void close() {
        streams.shutdownNow();
    }

    static SseEmitter.SseEventBuilder event(GenerationTask.Progress progress) {
        return SseEmitter.event().name("progress").reconnectTime(1500).data(progress, MediaType.APPLICATION_JSON);
    }

    private final class Connection {
        private final long projectId;
        private final String taskId;
        private final SseEmitter emitter;
        private GenerationTask.Progress previous;
        private long lastSent = System.nanoTime();
        private boolean closed;

        private Connection(long projectId, String taskId, SseEmitter emitter) {
            this.projectId = projectId;
            this.taskId = taskId;
            this.emitter = emitter;
        }

        private void send() {
            if (closed) {
                return;
            }
            try {
                var progress = find(projectId, taskId).progress();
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
