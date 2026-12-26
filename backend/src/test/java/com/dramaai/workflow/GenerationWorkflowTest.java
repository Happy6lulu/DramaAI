package com.dramaai.workflow;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.dramaai.dto.GenerationResponse;
import com.dramaai.entity.GenTaskLog;
import com.dramaai.entity.StoryProject;
import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ProjectStatus;
import com.dramaai.enums.ShotStatus;
import com.dramaai.enums.StepType;
import com.dramaai.llm.PromptAnchorBuilder;
import com.dramaai.mapper.GenTaskLogMapper;
import com.dramaai.mapper.StoryProjectMapper;
import com.dramaai.mapper.StoryShotMapper;
import com.dramaai.media.MediaCallException;
import com.dramaai.media.MediaArtifactCache;
import com.dramaai.media.MockMediaClient;
import com.dramaai.media.ShotMediaContext;
import com.dramaai.service.ProjectService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static com.dramaai.enums.StepType.FFMPEG_CONCAT;
import static com.dramaai.enums.StepType.FFMPEG_SHOT;
import static com.dramaai.enums.StepType.IMAGE;
import static com.dramaai.enums.StepType.TTS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GenerationWorkflowTest {
    private final ProjectService projects = mock(ProjectService.class);
    private final StoryProjectMapper projectMapper = mock(StoryProjectMapper.class);
    private final StoryShotMapper shotMapper = mock(StoryShotMapper.class);
    private final GenTaskLogMapper logMapper = mock(GenTaskLogMapper.class);
    private final StoryProject project = new StoryProject();
    private final List<StoryShot> shots = IntStream.rangeClosed(1, 3).mapToObj(GenerationWorkflowTest::shot).toList();
    private final List<GenTaskLog> logs = new ArrayList<>();

    @BeforeAll
    static void initializeLambdaColumns() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "generation-tests");
        TableInfoHelper.initTableInfo(assistant, StoryShot.class);
        TableInfoHelper.initTableInfo(assistant, StoryProject.class);
    }

    @BeforeEach
    void setup() {
        project.setId(7L);
        project.setStyleAnchor("水墨");
        project.setCharacterAnchor("白衣");
        project.setTotalDurationMs(0L);
        when(projects.lockProject(7L)).thenReturn(project);
        when(projects.loadShots(7L)).thenReturn(shots);
        when(shotMapper.update(isNull(), any())).thenReturn(1);
        when(logMapper.insert(any(GenTaskLog.class))).thenAnswer(call -> {
            logs.add(call.getArgument(0));
            return 1;
        });
    }

    @Test
    void recordsContentCacheHitAsReusedAndSkipsTtsCall() {
        var media = spy(new MockMediaClient(2, IMAGE, "none"));
        var workflow = workflow(media);
        var artifact = new MediaArtifactCache.Artifact("mock://cache/audio.mp3", 1000, "previous", 100, List.of());
        workflow.setCache((operation, text, generate) -> new MediaArtifactCache.Lookup(artifact, true));
        StoryShot shot = shots.getFirst();
        assertNull(workflow.renderAsyncStep(project, shots, shot, TTS));
        assertEquals(artifact.url(), shot.getAudioUrl());
        assertEquals(1, logs.size());
        assertEquals(TTS, logs.getFirst().getStepType());
        assertTrue(logs.getFirst().getIsReused());
        assertEquals(0L, logs.getFirst().getCostMs());
        verify(media, never()).synthesize(any(), any());
    }

    @Test
    void generatesInShotOrderAndPassesAnchoredPromptThenReusesFinal() {
        var media = spy(new MockMediaClient(2, IMAGE, "none"));
        var workflow = workflow(media);
        var first = workflow.generateVideo(7L);
        assertComplete(first, 10, 0);
        assertEquals(3000L, first.totalDurationMs());
        assertEquals(List.of(TTS, IMAGE, FFMPEG_SHOT, TTS, IMAGE, FFMPEG_SHOT, TTS, IMAGE, FFMPEG_SHOT, FFMPEG_CONCAT),
                logs.stream().map(GenTaskLog::getStepType).toList());
        assertTrue(logs.stream().allMatch(log -> log.getExternalTaskId() != null && log.getCostMs() >= 0));
        verify(media).generate(eq(new ShotMediaContext(7, 102, 2, 1)), eq("画风锚点：水墨\n角色锚点：白衣\n雨中"));
        assertEquals("雨中", shots.get(1).getImagePrompt());

        project.setFinalVideoUrl(first.finalVideoUrl());
        project.setTotalDurationMs(first.totalDurationMs());
        logs.clear();
        var reused = workflow.generateVideo(7L);
        assertComplete(reused, 0, 10);
        assertEquals(first.finalVideoUrl(), reused.finalVideoUrl());
    }

    @Test
    void rerunsNarrationAndRenderForOnlySecondShot() {
        var workflow = generatedBaseline();
        StoryShot second = shots.get(1);
        second.setAudioUrl(null);
        second.setAudioDurationMs(null);
        second.setSubtitleJson(null);
        second.setVideoUrl(null);
        assertIncremental(workflow, List.of(TTS, FFMPEG_SHOT, FFMPEG_CONCAT));
    }

    @Test
    void rerunsImageAndRenderForOnlySecondShot() {
        var workflow = generatedBaseline();
        shots.get(1).setImageUrl(null);
        shots.get(1).setVideoUrl(null);
        assertIncremental(workflow, List.of(IMAGE, FFMPEG_SHOT, FFMPEG_CONCAT));
    }

    @Test
    void rerunsRenderForOnlySecondShotOnCameraEdit() {
        var workflow = generatedBaseline();
        shots.get(1).setVideoUrl(null);
        assertIncremental(workflow, List.of(FFMPEG_SHOT, FFMPEG_CONCAT));
    }

    @Test
    void resumesAfterOneImageFailureAndReusesOtherShots() {
        var media = new MockMediaClient(2, IMAGE, "once");
        var workflow = workflow(media);
        assertImageFailure(workflow.generateVideo(7L));

        logs.clear();
        assertIncremental(workflow, List.of(IMAGE, FFMPEG_SHOT, FFMPEG_CONCAT));
    }

    @Test
    void retriesTargetAndConcatenatesWhenAllShotsAreReady() {
        var media = new MockMediaClient(2, IMAGE, "once");
        var workflow = workflow(media);
        assertImageFailure(workflow.generateVideo(7L));
        logs.clear();

        assertComplete(workflow.retryShot(7L, 102L), 3, 1);
        assertEquals(List.of(TTS, IMAGE, FFMPEG_SHOT, FFMPEG_CONCAT), logs.stream().map(GenTaskLog::getStepType).toList());
        assertTrue(logs.stream().filter(log -> log.getShotId() != null).allMatch(log -> log.getShotId() == 102L));
    }

    @Test
    void persistentFaultKeepsTtsAndSkipsConcat() {
        var media = new MockMediaClient(2, IMAGE, "always");
        var workflow = workflow(media);
        assertImageFailure(workflow.generateVideo(7L));
        logs.clear();
        var retry = workflow.retryShot(7L, 102L);
        assertEquals(ProjectStatus.FAILED, retry.projectStatus());
        assertEquals(List.of(TTS, IMAGE), logs.stream().map(GenTaskLog::getStepType).toList());
        assertTrue(logs.getFirst().getIsReused());
        assertEquals("FAILED", logs.getLast().getStatus());
        assertNotNull(shots.get(1).getAudioUrl());
    }

    @Test
    void retryLeavesOtherPendingShotsUntouched() {
        var media = new MockMediaClient(2, IMAGE, "none");
        var result = workflow(media).retryShot(7L, 102L);
        assertEquals(ProjectStatus.STORYBOARDING, result.projectStatus());
        assertEquals(3, result.executedSteps());
        assertEquals(List.of(ShotStatus.PENDING, ShotStatus.VIDEO_DONE, ShotStatus.PENDING), shotStatuses());
        assertTrue(logs.stream().allMatch(log -> log.getShotId() == 102L));
    }

    @Test
    void rejectsInvalidOrEmptyStoryboardWith422() {
        var media = new MockMediaClient(2, IMAGE, "none");
        var workflow = workflow(media);
        shots.get(1).setStatus(ShotStatus.VALIDATION_ERROR);
        var invalid = assertThrows(ResponseStatusException.class, () -> workflow.generateVideo(7L));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, invalid.getStatusCode());
        assertTrue(invalid.getReason().contains("102"));

        when(projects.loadShots(7L)).thenReturn(List.of());
        var empty = assertThrows(ResponseStatusException.class, () -> workflow.generateVideo(7L));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, empty.getStatusCode());
        assertTrue(logs.isEmpty());
    }

    @Test
    void retriesFailedConcatWithoutRenderingShotsAgain() {
        var media = spy(new MockMediaClient(2, IMAGE, "none"));
        doThrow(new MediaCallException("concat unavailable", "concat-task"))
                .doCallRealMethod().when(media).concatShots(any(), eq(7L));
        var workflow = workflow(media);
        var first = workflow.generateVideo(7L);
        assertEquals(ProjectStatus.FAILED, first.projectStatus());
        assertEquals("concat unavailable", first.concatError());
        assertEquals("concat-task", logs.getLast().getExternalTaskId());
        assertTrue(shots.stream().allMatch(shot -> shot.getStatus() == ShotStatus.VIDEO_DONE));

        logs.clear();
        assertComplete(workflow.generateVideo(7L), 1, 9);
    }

    private GenerationWorkflow generatedBaseline() {
        var media = new MockMediaClient(2, IMAGE, "none");
        var workflow = workflow(media);
        assertComplete(workflow.generateVideo(7L), 10, 0);
        shots.get(1).setVersion(2);
        logs.clear();
        return workflow;
    }

    private void assertIncremental(GenerationWorkflow workflow, List<StepType> executed) {
        assertComplete(workflow.generateVideo(7L), executed.size(), 10 - executed.size());
        var actual = logs.stream().filter(log -> !log.getIsReused()).toList();
        assertEquals(executed, actual.stream().map(GenTaskLog::getStepType).toList());
        assertTrue(actual.stream().filter(log -> log.getShotId() != null).allMatch(log -> log.getShotId() == 102L));
    }

    private void assertImageFailure(GenerationResponse result) {
        assertEquals(ProjectStatus.FAILED, result.projectStatus());
        assertNull(result.finalVideoUrl());
        assertEquals(List.of(ShotStatus.DONE, ShotStatus.FAILED, ShotStatus.DONE), shotStatuses());
        assertNotNull(shots.get(1).getAudioUrl());
        assertNull(shots.get(1).getImageUrl());
        assertEquals(IMAGE, result.failedShots().getFirst().stepType());
        assertNotNull(result.failedShots().getFirst().externalTaskId());
        assertTrue(logs.stream().noneMatch(log -> log.getStepType() == FFMPEG_CONCAT));
    }

    private void assertComplete(GenerationResponse result, int executed, int reused) {
        assertEquals(ProjectStatus.DONE, result.projectStatus());
        assertEquals(executed, result.executedSteps());
        assertEquals(reused, result.reusedSteps());
        assertNotNull(result.finalVideoUrl());
        assertTrue(result.failedShots().isEmpty());
        assertTrue(shots.stream().allMatch(shot -> shot.getStatus() == ShotStatus.DONE));
        assertTrue(logs.stream().filter(GenTaskLog::getIsReused).allMatch(log -> log.getCostMs() == 0));
    }

    private List<ShotStatus> shotStatuses() {
        return shots.stream().map(StoryShot::getStatus).toList();
    }

    private GenerationWorkflow workflow(MockMediaClient media) {
        return new GenerationWorkflow(projects, projectMapper, shotMapper, logMapper,
                media, media, media, new PromptAnchorBuilder());
    }

    private static StoryShot shot(int index) {
        var shot = new StoryShot();
        shot.setId(100L + index);
        shot.setProjectId(7L);
        shot.setShotIndex(index);
        shot.setNarrationText("过桥");
        shot.setImagePrompt("雨中");
        shot.setCameraMotion("zoom_in");
        shot.setStatus(ShotStatus.PENDING);
        shot.setVersion(1);
        return shot;
    }
}
