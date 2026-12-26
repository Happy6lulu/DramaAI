package com.dramaai.async;

import com.dramaai.controller.GenerationController;
import com.dramaai.entity.StoryProject;
import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ProjectStatus;
import com.dramaai.enums.ShotStatus;
import com.dramaai.enums.StepType;
import com.dramaai.middleware.DistributedLock;
import com.dramaai.service.ProjectService;
import com.dramaai.workflow.GenerationWorkflow;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AsyncGenerationTest {
    private static final String ID = "f91802ca-e4e8-49f2-b8e9-074f7801957a";
    private final GenerationTaskStore store = mock(GenerationTaskStore.class);
    private final ProjectService projects = mock(ProjectService.class);
    private final GenerationWorkflow workflow = mock(GenerationWorkflow.class);
    private final DistributedLock locks = mock(DistributedLock.class);
    private final AsyncGeneration async = new AsyncGeneration(store, projects, workflow,
            new StaticListableBeanFactory(Map.of("lock", locks)).getBeanProvider(DistributedLock.class),
            Duration.ofSeconds(30), 2);
    private final StoryProject project = new StoryProject();
    private final StoryShot shot = new StoryShot();
    private final TaskMessage message = new TaskMessage(ID, 0);
    private final GenerationTask.Plan plan = new GenerationTask.Plan(List.of(new GenerationTask.ShotVersion(91, 1)),
            List.of(new GenerationTask.Step(91L, StepType.TTS), new GenerationTask.Step(null, StepType.FFMPEG_CONCAT)));

    @BeforeEach
    void setup() {
        project.setId(19L);
        shot.setId(91L);
        shot.setVersion(1);
        shot.setStatus(ShotStatus.PENDING);
        when(projects.lockProject(19)).thenReturn(project);
        when(projects.loadShots(19)).thenReturn(List.of(shot));
        when(locks.acquire("project:19", Duration.ofSeconds(30))).thenReturn(Optional.of(() -> {}));
    }

    @Test
    void acceptsWith202AndCoalescesWhileExistingTaskIsActive() {
        when(store.active(19)).thenReturn(task(0, "QUEUED", 0));
        var provider = new StaticListableBeanFactory(Map.of("async", async)).getBeanProvider(AsyncGeneration.class);
        var response = new GenerationController(workflow, provider).generate(19);
        assertEquals(HttpStatus.ACCEPTED, response.getStatusCode());
        assertEquals(new AsyncGeneration.Accepted(ID), response.getBody().data());
        verify(store, never()).insert(any());
        verifyNoInteractions(workflow);
    }

    @Test
    void commitsStepOnceAndSkipsARepeatedDelivery() {
        var queued = task(0, "QUEUED", 0);
        when(store.get(ID)).thenReturn(queued, queued, task(1, "RUNNING", 0));
        assertEquals(AsyncGeneration.Delivery.ACK, async.consume(message, 0));
        assertEquals(AsyncGeneration.Delivery.ACK, async.consume(message, 0));
        verify(workflow).renderAsyncStep(project, List.of(shot), shot, StepType.TTS);
        verify(store).completeStep(queued);
    }

    @Test
    void retriesOncePerAttemptThenRoutesToDlqAndRecordsFailure() {
        var queued = task(0, "QUEUED", 0);
        var retrying = task(0, "RETRYING", 1);
        var finalAttempt = task(0, "RETRYING", 2);
        var failed = task(0, "FAILED", 3);
        when(store.get(ID)).thenReturn(queued, queued, retrying, retrying, finalAttempt, finalAttempt, failed);
        when(workflow.renderAsyncStep(project, List.of(shot), shot, StepType.TTS)).thenReturn("provider failed");
        var transport = new RocketTaskTransport(async, "127.0.0.1:9876", "test", "test-worker", 2, 3);
        var context = new ConsumeConcurrentlyContext(null);
        var incoming = new MessageExt();
        incoming.setBody(message.key().getBytes(StandardCharsets.UTF_8));
        assertEquals(ConsumeConcurrentlyStatus.RECONSUME_LATER, transport.receive(List.of(incoming), context));
        assertEquals(3, context.getDelayLevelWhenNextConsume());
        assertEquals(AsyncGeneration.Delivery.RETRY, async.consume(message, 0));
        incoming.setReconsumeTimes(2);
        assertEquals(ConsumeConcurrentlyStatus.RECONSUME_LATER, transport.receive(List.of(incoming), context));
        assertEquals(-1, context.getDelayLevelWhenNextConsume());
        assertEquals(AsyncGeneration.Delivery.DEAD_LETTER, async.consume(message, 2));
        verify(workflow, times(2)).renderAsyncStep(project, List.of(shot), shot, StepType.TTS);
        verify(store).failStep(queued, "provider failed", 1, false);
        verify(store).failStep(finalAttempt, "provider failed", 3, true);
        verify(workflow).setAsyncProjectStatus(19, ProjectStatus.FAILED);
    }

    @Test
    void contendedLeaseAndChangedVersionPreventProviderCalls() {
        var queued = task(0, "QUEUED", 0);
        when(store.get(ID)).thenReturn(queued);
        when(locks.acquire("project:19", Duration.ofSeconds(30))).thenReturn(Optional.empty());
        assertEquals(AsyncGeneration.Delivery.RETRY, async.consume(message, 0));
        shot.setVersion(2);
        assertEquals(AsyncGeneration.Delivery.ACK, async.consume(message, 1));
        verify(store).failStep(queued, "分镜版本已更新，请提交新的生成任务", 1, true);
        verify(workflow, never()).renderAsyncStep(any(), anyList(), any(), any());
    }

    @Test
    void progressProducesNamedSseSnapshotWithSnakeCaseAndSteps() throws Exception {
        var progress = task(1, "RUNNING", 0).progress();
        var json = new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
        var chunks = GenerationProgressController.event(progress).build().stream().toList();
        assertTrue(chunks.getFirst().getData().toString().contains("event:progress\n"));
        assertTrue(chunks.getFirst().getData().toString().contains("retry:1500\n"));
        var data = json.readTree(json.writeValueAsString(chunks.get(1).getData()));
        assertEquals(ID, data.path("task_id").asText());
        assertEquals(50, data.path("percent").asInt());
        assertEquals("91", data.at("/steps/0/shot_id").asText());
        assertEquals("DONE", data.at("/steps/0/status").asText());
        assertEquals("FFMPEG_CONCAT", data.at("/steps/1/step_type").asText());
    }

    private GenerationTask task(int cursor, String state, int retries) {
        return new GenerationTask(ID, 19, null, plan, cursor, state, retries, null);
    }
}
