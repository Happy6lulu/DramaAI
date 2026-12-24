package com.dramaai.workflow;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.dramaai.entity.GenTaskLog;
import com.dramaai.entity.StoryProject;
import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ProjectStatus;
import com.dramaai.enums.ShotStatus;
import com.dramaai.enums.StepType;
import com.dramaai.llm.JsonShotParser;
import com.dramaai.llm.LlmClient;
import com.dramaai.llm.ShotDraftDTO;
import com.dramaai.llm.ShotFallback;
import com.dramaai.llm.ShotValidator;
import com.dramaai.llm.StoryboardProperties;
import com.dramaai.mapper.GenTaskLogMapper;
import com.dramaai.mapper.StoryProjectMapper;
import com.dramaai.mapper.StoryShotMapper;
import com.dramaai.service.ProjectService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StoryboardWorkflowTest {
    private static final String TWO_SHOTS = """
            [
              {"shot_index":1,"narration_text":"一场暴雨。","image_prompt":"石阶","camera_motion":"zoom_in"},
              {"shot_index":2,"narration_text":"她抬起头。","image_prompt":"","camera_motion":"pan_left"}
            ]
            """;
    private static final String FIX = """
            {"shot_index":2,"narration_text":"不应覆盖原台词","image_prompt":"女子站在雨中","camera_motion":"zoom_out"}
            """;
    private static final String BAD_REPAIR = """
            {"shot_index":2,"image_prompt":""}
            """;

    private final StoryProjectMapper projectMapper = mock(StoryProjectMapper.class);
    private final StoryShotMapper shotMapper = mock(StoryShotMapper.class);
    private final GenTaskLogMapper logMapper = mock(GenTaskLogMapper.class);
    private final LlmClient llm = mock(LlmClient.class);
    private final ProjectService projects = spy(new ProjectService(projectMapper, shotMapper, logMapper,
            new ShotValidator(new StoryboardProperties(1, 8, 1, 300, 2, false)), new DirtyInvalidationPlanner()));

    @BeforeAll
    static void initializeLambdaColumns() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "storyboard-tests");
        TableInfoHelper.initTableInfo(assistant, StoryShot.class);
        TableInfoHelper.initTableInfo(assistant, StoryProject.class);
        TableInfoHelper.initTableInfo(assistant, GenTaskLog.class);
    }

    @BeforeEach
    void setup() {
        StoryProject project = new StoryProject();
        project.setId(9L);
        project.setStatus(ProjectStatus.DRAFT);
        project.setNovelText("小说");
        project.setStyleAnchor("画风");
        project.setCharacterAnchor("角色");
        doReturn(project).when(projects).lockProject(9L);
        when(llm.splitToShots("小说", "画风", "角色")).thenReturn(TWO_SHOTS);
        when(shotMapper.insert(any(StoryShot.class))).thenAnswer(call -> {
            StoryShot shot = call.getArgument(0);
            shot.setId(100L + shot.getShotIndex());
            return 1;
        });
        when(shotMapper.update(isNull(), any())).thenReturn(1);
    }

    @Test
    void repairsOnlyFailingShotAndKeepsUnflaggedFields() {
        when(llm.repairSingleShot(any(), any(), eq("画风"), eq("角色"))).thenReturn(FIX);
        when(shotMapper.selectList(any())).thenReturn(List.of(), List.of(clean(), problem("女子站在雨中", 2)));
        var result = workflow(false).generateStoryboard(9L);

        assertEquals(1, result.repairRounds());
        assertTrue(result.remainingErrors().isEmpty());
        assertEquals(List.of(1, 2), result.shots().stream().map(shot -> shot.version()).toList());
        verify(llm, never()).repairSingleShot(argThat(shot -> shot.shotIndex() == 1), any(), any(), any());
        verify(llm).repairSingleShot(eq(new ShotDraftDTO(2, "她抬起头。", "", "pan_left")),
                argThat(errors -> errors.size() == 1 && errors.getFirst().field().equals("image_prompt")),
                eq("画风"), eq("角色"));
        verifyOnlyProblemUpdated("女子站在雨中");

        var logs = ArgumentCaptor.forClass(GenTaskLog.class);
        verify(logMapper, times(2)).insert(logs.capture());
        assertEquals(StepType.LLM_SPLIT, logs.getAllValues().getFirst().getStepType());
        assertNull(logs.getAllValues().getFirst().getShotId());
        assertEquals(StepType.LLM_REPAIR, logs.getValue().getStepType());
        assertEquals(102L, logs.getValue().getShotId());
        assertEquals("SUCCESS", logs.getValue().getStatus());
    }

    @Test
    void stopsAtConfiguredRoundLimitAndKeepsUnrepairedShot() {
        when(llm.repairSingleShot(any(), any(), any(), any())).thenReturn(BAD_REPAIR);
        when(shotMapper.selectList(any())).thenReturn(List.of(), List.of(clean(), problem("", 1)));
        var result = workflow(false).generateStoryboard(9L);

        assertEquals(2, result.repairRounds());
        assertFalse(result.fallbackApplied());
        assertEquals("image_prompt", result.remainingErrors().getFirst().field());
        assertEquals(ShotStatus.VALIDATION_ERROR, result.shots().getLast().status());
        verify(llm, times(2)).repairSingleShot(any(), any(), any(), any());
        verify(shotMapper, never()).update(isNull(), any());
    }

    @Test
    void appliesOptionalFallbackAfterTheRoundLimit() {
        when(llm.repairSingleShot(any(), any(), any(), any())).thenReturn(BAD_REPAIR);
        String template = "第 2 镜，围绕当前剧情的主体、场景与光影构图";
        when(shotMapper.selectList(any())).thenReturn(List.of(), List.of(clean(), problem(template, 2)));
        var result = workflow(true).generateStoryboard(9L);

        assertEquals(2, result.repairRounds());
        assertTrue(result.fallbackApplied());
        assertTrue(result.remainingErrors().isEmpty());
        verify(llm, times(2)).repairSingleShot(any(), any(), any(), any());
        verifyOnlyProblemUpdated(template);
        verify(logMapper).insert(argThat((GenTaskLog log) -> "已应用模板兜底".equals(log.getErrorMsg())
                && log.getShotId() == 102L));
    }

    @Test
    void retriesUnreadableSplitOnlyOnceAndReturnsFailure() {
        when(llm.splitToShots("小说", "画风", "角色")).thenReturn("not JSON", "[}");
        var result = workflow(false).generateStoryboard(9L);
        assertEquals(ProjectStatus.FAILED, result.projectStatus());
        assertTrue(result.remainingErrors().getFirst().reason().contains("两次解析均失败"));
        verify(llm, times(2)).splitToShots(any(), any(), any());
        verify(shotMapper, never()).insert(any(StoryShot.class));
        verify(logMapper, times(2)).insert(argThat((GenTaskLog log) -> "FAILED".equals(log.getStatus())));
    }

    @Test
    void rejectsDuplicateIndexesBeforeReplacingOldRows() {
        when(llm.splitToShots("小说", "画风", "角色")).thenReturn(TWO_SHOTS.replace("\"shot_index\":2", "\"shot_index\":1"));
        when(shotMapper.selectList(any())).thenReturn(List.of(clean()));
        var result = workflow(false).generateStoryboard(9L);
        assertEquals(ProjectStatus.FAILED, result.projectStatus());
        assertEquals(1, result.totalShots());
        assertTrue(result.remainingErrors().stream().anyMatch(error -> error.reason().contains("重复")));
        verify(shotMapper, never()).delete(any());
        verify(llm).splitToShots(any(), any(), any());
    }

    @Test
    void protectsMediaShotsEvenAfterAnEditReturnsThemToPending() {
        when(shotMapper.selectList(any())).thenReturn(List.of(clean()));
        when(logMapper.exists(any())).thenReturn(true);

        var conflict = assertThrows(ResponseStatusException.class, () -> workflow(false).generateStoryboard(9L));

        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        verify(shotMapper, never()).delete(any());
        verify(llm, never()).splitToShots(any(), any(), any());
    }

    @Test
    void manualRepairCallsOneShotOnce() {
        doReturn(problem("", 1), problem("女子站在雨中", 2)).when(projects).requireShot(9L, 102L);
        when(llm.repairSingleShot(any(), any(), any(), any())).thenReturn(FIX);
        var result = workflow(true).repairShot(9L, 102L);
        assertEquals(2, result.shot().version());
        assertTrue(result.remainingErrors().isEmpty());
        verify(llm).repairSingleShot(any(), any(), any(), any());
        verifyOnlyProblemUpdated("女子站在雨中");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void verifyOnlyProblemUpdated(String prompt) {
        ArgumentCaptor<LambdaUpdateWrapper<StoryShot>> wrapper = ArgumentCaptor.forClass((Class) LambdaUpdateWrapper.class);
        verify(shotMapper).update(isNull(), wrapper.capture());
        var update = wrapper.getValue();
        assertTrue(update.getSqlSet().replace(" ", "").contains("version=version+1"), update::getSqlSet);
        update.getSqlSegment();
        var values = update.getParamNameValuePairs().values();
        assertTrue(values.containsAll(List.of(102L, "她抬起头。", "pan_left", prompt)));
        assertFalse(values.contains(101L));
        assertFalse(values.contains("不应覆盖原台词"));
    }

    private StoryboardWorkflow workflow(boolean enableFallback) {
        var settings = new StoryboardProperties(1, 8, 1, 300, 2, enableFallback);
        return new StoryboardWorkflow(projects, projectMapper, shotMapper, logMapper, llm,
                new JsonShotParser(new ObjectMapper()), new ShotValidator(settings), new ShotFallback(settings), settings);
    }

    private StoryShot clean() {
        return row(1, "一场暴雨。", "石阶", "zoom_in", 1);
    }

    private StoryShot problem(String prompt, int version) {
        return row(2, "她抬起头。", prompt, "pan_left", version);
    }

    private StoryShot row(int index, String narration, String prompt, String motion, int version) {
        StoryShot shot = new StoryShot();
        shot.setId(100L + index);
        shot.setProjectId(9L);
        shot.setShotIndex(index);
        shot.setNarrationText(narration);
        shot.setImagePrompt(prompt);
        shot.setCameraMotion(motion);
        shot.setVersion(version);
        shot.setStatus(prompt.isEmpty() ? ShotStatus.VALIDATION_ERROR : ShotStatus.PENDING);
        return shot;
    }
}
