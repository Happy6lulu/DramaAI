package com.dramaai.async;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.dramaai.entity.StoryProject;
import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ShotStatus;
import com.dramaai.enums.StepType;
import com.dramaai.llm.PromptAnchorBuilder;
import com.dramaai.mapper.GenTaskLogMapper;
import com.dramaai.mapper.StoryProjectMapper;
import com.dramaai.mapper.StoryShotMapper;
import com.dramaai.media.MockMediaClient;
import com.dramaai.middleware.DistributedLock;
import com.dramaai.service.ProjectService;
import com.dramaai.workflow.GenerationWorkflow;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

import static com.dramaai.async.AsyncGeneration.Delivery.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ParallelGenerationTest {
    private final GenerationTaskStore store = mock(GenerationTaskStore.class);
    private final ProjectService projects = mock(ProjectService.class);
    private final DistributedLock redis = mock(DistributedLock.class);
    private final StoryProject project = new StoryProject();
    private final List<StoryShot> shots = List.of(shot(1), shot(2));
    private final Map<Integer, GenerationWork> work = new ConcurrentSkipListMap<>();
    private final Map<Integer, ReentrantLock> workLocks = Map.of(0, new ReentrantLock(), 3, new ReentrantLock(),
            6, new ReentrantLock());
    private final ReentrantLock projectLock = new ReentrantLock();
    private final AtomicReference<GenerationTask> task = new AtomicReference<>();
    private AsyncGeneration generation;

    @BeforeAll
    static void initializeMapperColumns() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "parallel-generation");
        TableInfoHelper.initTableInfo(assistant, StoryShot.class);
        TableInfoHelper.initTableInfo(assistant, StoryProject.class);
    }

    @BeforeEach
    void setup() {
        project.setId(19L);
        project.setStyleAnchor("Style");
        project.setCharacterAnchor("Character");
        project.setTotalDurationMs(0L);
        var steps = Stream.concat(shots.stream().flatMap(shot -> GenerationWorkflow.SHOT_STEPS.stream()
                .map(step -> new GenerationTask.Step(shot.getId(), step))),
                Stream.of(new GenerationTask.Step(null, StepType.FFMPEG_CONCAT))).toList();
        var versions = shots.stream().map(shot -> new GenerationTask.ShotVersion(shot.getId(), shot.getVersion())).toList();
        task.set(new GenerationTask("test-task", 19, null, new GenerationTask.Plan(versions, steps, true),
                0, "QUEUED", 0, null));
        work.put(0, new GenerationWork(0, 0, 0, 0, "QUEUED", 0, null));
        work.put(3, new GenerationWork(3, 3, 0, 0, "QUEUED", 0, null));
        work.put(6, new GenerationWork(6, 6, 0, 0, "PENDING", 0, null));
        when(store.get("test-task")).thenAnswer(call -> task.get());
        when(store.lockWork(any())).thenAnswer(call -> {
            TaskMessage message = call.getArgument(0);
            return work.get(message.index() / 3 * 3);
        });
        when(store.work("test-task")).thenAnswer(call -> List.copyOf(work.values()));
        doAnswer(call -> {
            GenerationWork item = call.getArgument(1);
            work.put(item.index(), item);
            return null;
        }).when(store).updateWork(eq("test-task"), any(), anyBoolean());
        doAnswer(call -> {
            List<GenerationWork> entries = call.getArgument(1);
            int completed = entries.stream().mapToInt(item -> Integer.bitCount(item.completedMask())).sum();
            var current = task.get();
            task.set(new GenerationTask(current.id(), 19, null, current.plan(), completed,
                    call.getArgument(2), 0, call.getArgument(3)));
            return null;
        }).when(store).summarize(any(), anyList(), anyString(), nullable(String.class));
        doAnswer(call -> {
            work.put(6, new GenerationWork(6, 6, 0, 0, "QUEUED", 0, null));
            return null;
        }).when(store).queueConcat(any());
        when(projects.lockProject(19)).thenAnswer(call -> {
            projectLock.lock();
            return project;
        });
        when(projects.requireProject(19)).thenReturn(project);
        when(projects.loadShots(19)).thenReturn(shots);
        when(projects.loadShotVersions(19)).thenReturn(shots);
        for (var shot : shots) {
            when(projects.requireShot(19, shot.getId())).thenReturn(shot);
        }
        when(redis.acquire(anyString(), eq(Duration.ZERO))).thenReturn(Optional.of(() -> {}));
    }

    @AfterEach
    void closeIo() {
        if (generation != null) {
            generation.close();
        }
    }

    @Test
    void overlapsBothProvidersAcrossShotsAndConcatsExactlyOnce() throws Exception {
        var media = spy(new MockMediaClient(2, StepType.IMAGE, "none"));
        var providers = new CyclicBarrier(4);
        doAnswer(call -> {
            providers.await(5, TimeUnit.SECONDS);
            return call.callRealMethod();
        }).when(media).synthesize(any(), anyString());
        doAnswer(call -> {
            providers.await(5, TimeUnit.SECONDS);
            return call.callRealMethod();
        }).when(media).generate(any(), anyString());
        start(media);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> consume(0, 0));
            var second = workers.submit(() -> consume(3, 0));
            assertEquals(ACK, first.get(10, TimeUnit.SECONDS));
            assertEquals(ACK, second.get(10, TimeUnit.SECONDS));
            assertEquals(4, task.get().progress(store.work("test-task")).completedSteps());
            var firstVideo = workers.submit(() -> consume(2, 0));
            var secondVideo = workers.submit(() -> consume(5, 0));
            assertEquals(ACK, firstVideo.get(10, TimeUnit.SECONDS));
            assertEquals(ACK, secondVideo.get(10, TimeUnit.SECONDS));
            var concat = workers.submit(() -> consume(6, 0));
            var duplicate = workers.submit(() -> consume(6, 0));
            assertEquals(ACK, concat.get(10, TimeUnit.SECONDS));
            assertEquals(ACK, duplicate.get(10, TimeUnit.SECONDS));
        }
        for (var shot : shots) {
            assertEquals(ShotStatus.DONE, shot.getStatus());
            assertTrue(shot.getAudioUrl().contains("/shots/" + shot.getId() + "/"));
            assertTrue(shot.getImageUrl().contains("/shots/" + shot.getId() + "/"));
            assertTrue(shot.getVideoUrl().contains("/shots/" + shot.getId() + "/"));
            verify(redis, times(2)).acquire("shot:" + shot.getId(), Duration.ZERO);
        }
        verify(store).queueConcat(any());
        verify(redis).acquire("project:19", Duration.ZERO);
        verify(media).concatShots(shots.stream().map(StoryShot::getVideoUrl).toList(), 19L);
        assertEquals(100, task.get().progress(store.work("test-task")).percent());
    }

    @Test
    void terminalShotFailureKeepsOtherShotsAndSuccessfulSiblingArtifact() {
        var media = spy(new MockMediaClient(2, StepType.IMAGE, "always"));
        start(media);
        assertEquals(RETRY, consume(3, 0));
        assertEquals(DEAD_LETTER, consume(3, 1));
        assertEquals("RUNNING", task.get().status());
        assertNotNull(shots.get(1).getAudioUrl());
        assertEquals(ACK, consume(0, 0));
        assertEquals(ACK, consume(2, 0));
        assertEquals("FAILED", task.get().status());
        assertEquals(ShotStatus.DONE, shots.getFirst().getStatus());
        assertEquals(ShotStatus.FAILED, shots.get(1).getStatus());
        assertNotNull(shots.getFirst().getVideoUrl());
        assertEquals(DEAD_LETTER, consume(3, 1));
        var snapshot = task.get().progress(store.work("test-task"));
        assertEquals(4, snapshot.completedSteps());
        assertEquals("FAILED", snapshot.steps().get(4).status());
        verify(media, times(2)).synthesize(any(), anyString());
        verify(media, never()).concatShots(anyList(), anyLong());
    }

    @Test
    void editsDuringProviderCallDiscardStaleResult() {
        var media = spy(new MockMediaClient(2, StepType.IMAGE, "none"));
        var currentVersion = new AtomicReference<>(shots);
        when(projects.loadShotVersions(19)).thenAnswer(call -> currentVersion.get());
        doAnswer(call -> {
            StoryShot edited = shot(1);
            edited.setVersion(2);
            currentVersion.set(List.of(edited, shots.get(1)));
            return call.callRealMethod();
        }).when(media).generate(any(), anyString());
        start(media);
        assertEquals(ACK, consume(0, 0));
        assertEquals("FAILED", task.get().status());
        assertNull(shots.getFirst().getAudioUrl());
        assertNull(shots.getFirst().getImageUrl());
        verify(store, never()).updateWork(anyString(), any(), anyBoolean());
    }

    private void start(MockMediaClient media) {
        var shotMapper = mock(StoryShotMapper.class);
        when(shotMapper.update(isNull(), any())).thenReturn(1);
        var workflow = new GenerationWorkflow(projects, mock(StoryProjectMapper.class), shotMapper,
                mock(GenTaskLogMapper.class), media, media, media, new PromptAnchorBuilder());
        generation = new AsyncGeneration(store, projects, workflow,
                new StaticListableBeanFactory(Map.of("redis", redis)).getBeanProvider(DistributedLock.class), 1);
    }

    private AsyncGeneration.Delivery consume(int index, int attempt) {
        var lock = workLocks.get(index / 3 * 3);
        lock.lock();
        try {
            return generation.consume(new TaskMessage("test-task", index), attempt);
        } finally {
            if (projectLock.isHeldByCurrentThread()) {
                projectLock.unlock();
            }
            lock.unlock();
        }
    }

    private static StoryShot shot(int index) {
        var shot = new StoryShot();
        shot.setId(90L + index);
        shot.setProjectId(19L);
        shot.setShotIndex(index);
        shot.setVersion(1);
        shot.setStatus(ShotStatus.PENDING);
        shot.setNarrationText("Narration " + index);
        shot.setImagePrompt("Prompt " + index);
        shot.setCameraMotion("zoom_in");
        return shot;
    }
}
