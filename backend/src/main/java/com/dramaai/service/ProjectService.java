package com.dramaai.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dramaai.dto.CreateProjectRequest;
import com.dramaai.dto.ProjectResponse;
import com.dramaai.dto.ShotResponse;
import com.dramaai.dto.TaskLogResponse;
import com.dramaai.dto.UpdateShotRequest;
import com.dramaai.entity.GenTaskLog;
import com.dramaai.entity.StoryProject;
import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ProjectStatus;
import com.dramaai.enums.ShotStatus;
import com.dramaai.llm.ShotDraftDTO;
import com.dramaai.llm.ShotValidator;
import com.dramaai.llm.ValidationError;
import com.dramaai.mapper.GenTaskLogMapper;
import com.dramaai.mapper.StoryProjectMapper;
import com.dramaai.mapper.StoryShotMapper;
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
        List<ShotResponse> shots = shotMapper.selectList(Wrappers.<StoryShot>lambdaQuery()
                        .eq(StoryShot::getProjectId, projectId)
                        .orderByAsc(StoryShot::getShotIndex))
                .stream()
                .map(ShotResponse::from)
                .toList();
        return ProjectResponse.from(project, shots);
    }

    @Transactional
    public ShotResponse updateShot(long projectId, long shotId, UpdateShotRequest request) {
        lockProject(projectId);
        StoryShot shot = requireShot(projectId, shotId);
        List<ValidationError> errors = shotValidator.validateShot(new ShotDraftDTO(
                shot.getShotIndex(), request.narrationText(), request.imagePrompt(), request.cameraMotion()));
        if (!errors.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, errors.stream().map(ValidationError::reason)
                    .collect(Collectors.joining("；")));
        }
        shotMapper.update(null, Wrappers.<StoryShot>lambdaUpdate()
                .eq(StoryShot::getId, shotId)
                .eq(StoryShot::getProjectId, projectId)
                .set(StoryShot::getNarrationText, request.narrationText())
                .set(StoryShot::getImagePrompt, request.imagePrompt())
                .set(StoryShot::getCameraMotion, request.cameraMotion())
                .set(shot.getStatus() == ShotStatus.VALIDATION_ERROR, StoryShot::getStatus, ShotStatus.PENDING)
                .setIncrBy(StoryShot::getVersion, 1));
        return ShotResponse.from(requireShot(projectId, shotId));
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

    // All storyboard mutations take this lock in their surrounding transaction.
    public StoryProject lockProject(long projectId) {
        StoryProject project = projectMapper.selectOne(Wrappers.<StoryProject>lambdaQuery()
                .eq(StoryProject::getId, projectId).last("FOR UPDATE"));
        if (project == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目不存在");
        }
        return project;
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

    private StoryProject requireProject(long projectId) {
        StoryProject project = projectMapper.selectById(projectId);
        if (project == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目不存在");
        }
        return project;
    }
}
