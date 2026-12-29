package com.dramaai.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dramaai.dto.CreateProjectRequest;
import com.dramaai.dto.ProjectResponse;
import com.dramaai.dto.ShotResponse;
import com.dramaai.dto.StepMetrics;
import com.dramaai.dto.TaskLogResponse;
import com.dramaai.dto.UpdateAnchorsRequest;
import com.dramaai.dto.UpdateShotRequest;
import com.dramaai.entity.GenTaskLog;
import com.dramaai.entity.StoryProject;
import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ProjectStatus;
import com.dramaai.llm.ShotDraftDTO;
import com.dramaai.llm.ShotValidator;
import com.dramaai.llm.StoryboardText;
import com.dramaai.mapper.GenTaskLogMapper;
import com.dramaai.mapper.StoryProjectMapper;
import com.dramaai.mapper.StoryShotMapper;
import com.dramaai.workflow.DirtyInvalidationPlanner;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProjectService {
    private final StoryProjectMapper projectMapper;
    private final StoryShotMapper shotMapper;
    private final GenTaskLogMapper logMapper;
    private final ShotValidator shotValidator;
    private final DirtyInvalidationPlanner invalidation;

    @Transactional
    public ProjectResponse create(CreateProjectRequest request) {
        StoryProject project = new StoryProject();
        project.setTitle(request.title());
        project.setNovelText(request.novelText());
        project.setStyleAnchor(request.styleAnchor());
        project.setCharacterAnchor(request.characterAnchor());
        project.setStatus(ProjectStatus.DRAFT);
        projectMapper.insert(project);
        return ProjectResponse.from(requireProject(project.getId()), List.of());
    }

    @Transactional(readOnly = true)
    public ProjectResponse get(long projectId) {
        StoryProject project = requireProject(projectId);
        return ProjectResponse.from(project, loadShots(projectId).stream().map(ShotResponse::from).toList());
    }

    @Transactional
    public ShotResponse updateShot(long projectId, long shotId, UpdateShotRequest request) {
        StoryProject project = lockProject(projectId);
        StoryShot shot = requireShot(projectId, shotId);
        requireTextCapacity(request.narrationText(), "narration_text");
        requireTextCapacity(request.imagePrompt(), "image_prompt");
        if (request.cameraMotion() == null || request.cameraMotion().length() > 32) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "camera_motion 须提交且不能超过 32 字符");
        }
        var draft = new ShotDraftDTO(shot.getShotIndex(), request.narrationText(), request.imagePrompt(),
                request.cameraMotion());
        persistShotEdit(project, shot, draft, shotValidator.validateShot(draft).isEmpty());
        return ShotResponse.from(requireShot(projectId, shotId));
    }

    @Transactional
    public ProjectResponse updateAnchors(long projectId, UpdateAnchorsRequest request) {
        StoryProject project = lockProject(projectId);
        String style = request.styleAnchor() == null ? project.getStyleAnchor() : StoryboardText.trim(request.styleAnchor());
        String character = request.characterAnchor() == null ? project.getCharacterAnchor()
                : StoryboardText.trim(request.characterAnchor());
        requireTextCapacity(style, "style_anchor");
        requireTextCapacity(character, "character_anchor");
        boolean styleChanged = DirtyInvalidationPlanner.changed(project.getStyleAnchor(), style);
        boolean characterChanged = DirtyInvalidationPlanner.changed(project.getCharacterAnchor(), character);
        if (styleChanged || characterChanged) {
            for (StoryShot shot : loadShots(projectId)) {
                int updated = shotMapper.update(null, invalidate(shot, invalidation.forAnchorEdit(shot))
                        .setIncrBy(StoryShot::getVersion, 1));
                requireUpdatedShot(updated);
            }
            projectMapper.update(null, clearFinalVideo(project)
                    .set(styleChanged, StoryProject::getStyleAnchor, style)
                    .set(characterChanged, StoryProject::getCharacterAnchor, character));
        }
        return get(projectId);
    }

    // Called by edits and repairs while holding the project lock.
    public void persistShotEdit(StoryProject project, StoryShot shot, ShotDraftDTO draft, boolean valid) {
        var plan = invalidation.forShotEdit(shot, draft, valid);
        int updated = shotMapper.update(null, invalidate(shot, plan)
                .set(StoryShot::getNarrationText, draft.narrationText())
                .set(StoryShot::getImagePrompt, draft.imagePrompt())
                .set(StoryShot::getCameraMotion, draft.cameraMotion())
                .setIncrBy(StoryShot::getVersion, 1));
        requireUpdatedShot(updated);
        if (plan.clearVideo() && (project.getFinalVideoUrl() != null || project.getStatus() == ProjectStatus.DONE
                || project.getTotalDurationMs() != null && project.getTotalDurationMs() != 0)) {
            projectMapper.update(null, clearFinalVideo(project));
        }
    }

    private LambdaUpdateWrapper<StoryShot> invalidate(StoryShot shot, DirtyInvalidationPlanner.Plan plan) {
        return Wrappers.<StoryShot>lambdaUpdate()
                .eq(StoryShot::getId, shot.getId())
                .eq(StoryShot::getProjectId, shot.getProjectId())
                .eq(StoryShot::getVersion, shot.getVersion())
                .set(StoryShot::getStatus, plan.status())
                .set(plan.clearAudio(), StoryShot::getAudioUrl, null)
                .set(plan.clearAudio(), StoryShot::getAudioDurationMs, null)
                .set(plan.clearAudio(), StoryShot::getSubtitleJson, null)
                .set(plan.clearImage(), StoryShot::getImageUrl, null)
                .set(plan.clearVideo(), StoryShot::getVideoUrl, null);
    }

    private LambdaUpdateWrapper<StoryProject> clearFinalVideo(StoryProject project) {
        return Wrappers.<StoryProject>lambdaUpdate().eq(StoryProject::getId, project.getId())
                .set(StoryProject::getFinalVideoUrl, null)
                .set(StoryProject::getTotalDurationMs, 0L)
                .set(project.getStatus() == ProjectStatus.DONE, StoryProject::getStatus, ProjectStatus.STORYBOARDING);
    }

    private static void requireUpdatedShot(int updated) {
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "分镜版本已更新，请重新查询");
        }
    }

    private static void requireTextCapacity(String value, String field) {
        if (!ShotValidator.fitsTextColumn(value)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " 须提交且不能超过 TEXT 字段容量");
        }
    }

    public List<StoryShot> loadShots(long projectId) {
        return shotMapper.selectList(Wrappers.<StoryShot>lambdaQuery()
                .eq(StoryShot::getProjectId, projectId).orderByAsc(StoryShot::getShotIndex));
    }

    public List<StoryShot> loadShotVersions(long projectId) {
        return shotMapper.selectList(Wrappers.<StoryShot>lambdaQuery().select(StoryShot::getId, StoryShot::getVersion)
                .eq(StoryShot::getProjectId, projectId).orderByAsc(StoryShot::getShotIndex));
    }

    public StoryShot requireShot(long projectId, long shotId) {
        StoryShot shot = shotMapper.selectOne(Wrappers.<StoryShot>lambdaQuery()
                .eq(StoryShot::getId, shotId)
                .eq(StoryShot::getProjectId, projectId));
        if (shot == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目下没有该分镜");
        }
        return shot;
    }

    // All project mutations take this lock in their surrounding transaction.
    public StoryProject lockProject(long projectId) {
        StoryProject project = projectMapper.selectOne(Wrappers.<StoryProject>lambdaQuery()
                .eq(StoryProject::getId, projectId).last("FOR UPDATE"));
        if (project == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目不存在");
        }
        return project;
    }

    @Transactional(readOnly = true)
    public List<StepMetrics> getMetrics(long projectId) {
        requireProject(projectId);
        return logMapper.selectMetrics(projectId);
    }

    @Transactional(readOnly = true)
    public List<TaskLogResponse> getLogs(long projectId) {
        requireProject(projectId);
        List<GenTaskLog> logs = logMapper.selectList(Wrappers.<GenTaskLog>lambdaQuery()
                .eq(GenTaskLog::getProjectId, projectId)
                .orderByDesc(GenTaskLog::getCreatedAt, GenTaskLog::getId));
        if (logs.isEmpty()) {
            return List.of();
        }

        Map<Long, Integer> shotIndexes = shotMapper.selectList(Wrappers.<StoryShot>lambdaQuery()
                        .select(StoryShot::getId, StoryShot::getShotIndex)
                        .eq(StoryShot::getProjectId, projectId))
                .stream()
                .collect(Collectors.toMap(StoryShot::getId, StoryShot::getShotIndex));
        return logs.stream()
                .map(log -> TaskLogResponse.from(log, shotIndexes.get(log.getShotId())))
                .toList();
    }

    public StoryProject requireProject(long projectId) {
        StoryProject project = projectMapper.selectById(projectId);
        if (project == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目不存在");
        }
        return project;
    }
}
