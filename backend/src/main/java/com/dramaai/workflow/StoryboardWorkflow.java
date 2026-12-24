package com.dramaai.workflow;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.dramaai.dto.ShotResponse;
import com.dramaai.entity.GenTaskLog;
import com.dramaai.entity.StoryProject;
import com.dramaai.entity.StoryShot;
import com.dramaai.enums.ProjectStatus;
import com.dramaai.enums.ShotStatus;
import com.dramaai.enums.StepType;
import com.dramaai.llm.JsonShotParser;
import com.dramaai.llm.LlmCallException;
import com.dramaai.llm.LlmClient;
import com.dramaai.llm.ShotDraftDTO;
import com.dramaai.llm.ShotFallback;
import com.dramaai.llm.ShotRepairResponseDTO;
import com.dramaai.llm.ShotValidator;
import com.dramaai.llm.StoryboardProperties;
import com.dramaai.llm.StoryboardResponseDTO;
import com.dramaai.llm.ValidationError;
import com.dramaai.mapper.GenTaskLogMapper;
import com.dramaai.mapper.StoryProjectMapper;
import com.dramaai.mapper.StoryShotMapper;
import com.dramaai.service.ProjectService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StoryboardWorkflow {
    private final ProjectService projects;
    private final StoryProjectMapper projectMapper;
    private final StoryShotMapper shotMapper;
    private final GenTaskLogMapper logMapper;
    private final LlmClient llm;
    private final JsonShotParser parser;
    private final ShotValidator validator;
    private final ShotFallback fallback;
    private final StoryboardProperties settings;

    @Transactional
    public StoryboardResponseDTO generateStoryboard(long projectId) {
        StoryProject project = projects.lockProject(projectId);
        requireEditableProject(project);
        List<StoryShot> oldShots = loadShots(projectId);
        if (oldShots.stream().anyMatch(shot -> shot.getStatus() != ShotStatus.PENDING
                && shot.getStatus() != ShotStatus.VALIDATION_ERROR)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "项目已有进入媒体阶段的分镜");
        }

        markProject(projectId, ProjectStatus.STORYBOARDING);
        SplitAttempt result = split(project);
        if (hasGlobalErrors(result.errors())) {
            markProject(projectId, ProjectStatus.FAILED);
            return response(projectId, ProjectStatus.FAILED, 0, false, result.errors(), oldShots);
        }

        Map<Integer, List<ValidationError>> errorsByIndex = result.errors().stream()
                .collect(Collectors.groupingBy(ValidationError::shotIndex));
        List<StoryShot> pendingRepair = replaceDrafts(projectId, oldShots, result.shots(), errorsByIndex);

        int rounds = 0;
        while (rounds < settings.maxRepairRounds() && !pendingRepair.isEmpty()) {
            rounds++;
            pendingRepair.removeIf(shot -> repair(project, shot, errorsByIndex.get(shot.getShotIndex())));
        }

        boolean fallbackApplied = false;
        if (settings.enableFallback()) {
            for (StoryShot shot : pendingRepair) {
                fallbackApplied |= applyFallback(projectId, shot);
            }
        }

        List<StoryShot> current = loadShots(projectId);
        List<ValidationError> errors = current.stream()
                .filter(shot -> shot.getStatus() == ShotStatus.VALIDATION_ERROR)
                .flatMap(shot -> validator.validateShot(draftOf(shot)).stream())
                .toList();
        return response(projectId, ProjectStatus.STORYBOARDING, rounds, fallbackApplied, errors, current);
    }

    @Transactional
    public ShotRepairResponseDTO repairShot(long projectId, long shotId) {
        StoryProject project = projects.lockProject(projectId);
        requireEditableProject(project);
        StoryShot shot = projects.requireShot(projectId, shotId);
        List<ValidationError> errors = validator.validateShot(draftOf(shot));
        if (shot.getStatus() != ShotStatus.VALIDATION_ERROR || errors.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该分镜没有可定向修复的校验错误");
        }
        if (repair(project, shot, errors)) {
            return new ShotRepairResponseDTO(ShotResponse.from(projects.requireShot(projectId, shotId)), List.of());
        }
        return new ShotRepairResponseDTO(ShotResponse.from(shot), errors);
    }

    private SplitAttempt split(StoryProject project) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            long started = System.nanoTime();
            try {
                List<ShotDraftDTO> shots = parser.parseStoryboard(
                        llm.splitToShots(project.getNovelText(), project.getStyleAnchor(), project.getCharacterAnchor()));
                List<ValidationError> errors = validator.validate(shots);
                String status = hasGlobalErrors(errors) ? "FAILED" : validationStatus(errors);
                logTask(project.getId(), null, StepType.LLM_SPLIT, started, status, describe(errors));
                return new SplitAttempt(shots, errors);
            } catch (JsonShotParser.ParseException exception) {
                logTask(project.getId(), null, StepType.LLM_SPLIT, started, "FAILED", exception.getMessage());
                if (attempt == 2) {
                    return failedSplit(exception.getMessage() + "，两次解析均失败");
                }
            } catch (LlmCallException exception) {
                logTask(project.getId(), null, StepType.LLM_SPLIT, started, "FAILED", exception.getMessage());
                return failedSplit(exception.getMessage());
            }
        }
        throw new IllegalStateException("Split attempts exhausted");
    }

    private SplitAttempt failedSplit(String reason) {
        return new SplitAttempt(List.of(), List.of(new ValidationError(null, "shots", reason)));
    }

    private boolean repair(StoryProject project, StoryShot shot, List<ValidationError> errors) {
        long started = System.nanoTime();
        ShotDraftDTO old = draftOf(shot);
        try {
            ShotDraftDTO proposed = parser.parseShot(
                    llm.repairSingleShot(old, errors, project.getStyleAnchor(), project.getCharacterAnchor()));
            if (!old.shotIndex().equals(proposed.shotIndex())) {
                logTask(project.getId(), shot.getId(), StepType.LLM_REPAIR, started, "VALIDATION_ERROR", "修复输出的镜号与目标不一致");
                return false;
            }

            ShotDraftDTO repaired = new ShotDraftDTO(old.shotIndex(),
                    repairField(errors, "narration_text") ? proposed.narrationText() : old.narrationText(),
                    repairField(errors, "image_prompt") ? proposed.imagePrompt() : old.imagePrompt(),
                    repairField(errors, "camera_motion") ? proposed.cameraMotion() : old.cameraMotion());
            List<ValidationError> remaining = validator.validateShot(repaired);
            if (remaining.isEmpty()) {
                updateRepaired(shot, repaired);
            }
            logTask(project.getId(), shot.getId(), StepType.LLM_REPAIR, started, validationStatus(remaining),
                    describe(remaining));
            return remaining.isEmpty();
        } catch (JsonShotParser.ParseException | LlmCallException exception) {
            logTask(project.getId(), shot.getId(), StepType.LLM_REPAIR, started, "FAILED", exception.getMessage());
            return false;
        }
    }

    private boolean applyFallback(long projectId, StoryShot shot) {
        long started = System.nanoTime();
        ShotDraftDTO draft = fallback.apply(draftOf(shot));
        List<ValidationError> errors = validator.validateShot(draft);
        if (!errors.isEmpty()) {
            logTask(projectId, shot.getId(), StepType.LLM_REPAIR, started, "VALIDATION_ERROR",
                    "模板兜底后仍有错误：" + describe(errors));
            return false;
        }
        updateRepaired(shot, draft);
        logTask(projectId, shot.getId(), StepType.LLM_REPAIR, started, "SUCCESS", "已应用模板兜底");
        return true;
    }

    private List<StoryShot> replaceDrafts(long projectId, List<StoryShot> oldShots, List<ShotDraftDTO> drafts,
                                         Map<Integer, List<ValidationError>> errorsByIndex) {
        if (!oldShots.isEmpty()) {
            // Keep historical log entries while releasing references to the replaced rows.
            logMapper.update(null, Wrappers.<GenTaskLog>lambdaUpdate()
                    .in(GenTaskLog::getShotId, oldShots.stream().map(StoryShot::getId).toList())
                    .set(GenTaskLog::getShotId, null));
            shotMapper.delete(Wrappers.<StoryShot>lambdaQuery().eq(StoryShot::getProjectId, projectId));
        }

        List<StoryShot> pending = new ArrayList<>();
        for (ShotDraftDTO draft : drafts) {
            StoryShot shot = new StoryShot();
            shot.setProjectId(projectId);
            shot.setShotIndex(draft.shotIndex());
            shot.setNarrationText(textForStorage(draft.narrationText()));
            shot.setImagePrompt(textForStorage(draft.imagePrompt()));
            String motion = draft.cameraMotion();
            shot.setCameraMotion(motion != null && motion.length() <= 32 ? motion : "");
            shot.setVersion(1);
            boolean invalid = errorsByIndex.containsKey(draft.shotIndex());
            shot.setStatus(invalid ? ShotStatus.VALIDATION_ERROR : ShotStatus.PENDING);
            shotMapper.insert(shot);
            if (invalid) {
                pending.add(shot);
            }
        }
        return pending;
    }

    private void updateRepaired(StoryShot shot, ShotDraftDTO draft) {
        int updated = shotMapper.update(null, Wrappers.<StoryShot>lambdaUpdate()
                .eq(StoryShot::getId, shot.getId())
                .eq(StoryShot::getProjectId, shot.getProjectId())
                .eq(StoryShot::getStatus, ShotStatus.VALIDATION_ERROR)
                .set(StoryShot::getNarrationText, draft.narrationText())
                .set(StoryShot::getImagePrompt, draft.imagePrompt())
                .set(StoryShot::getCameraMotion, draft.cameraMotion())
                .set(StoryShot::getStatus, ShotStatus.PENDING)
                .setIncrBy(StoryShot::getVersion, 1));
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "分镜状态已被更新，请重新查询");
        }
    }

    private List<StoryShot> loadShots(long projectId) {
        return shotMapper.selectList(Wrappers.<StoryShot>lambdaQuery().eq(StoryShot::getProjectId, projectId)
                .orderByAsc(StoryShot::getShotIndex));
    }

    private void markProject(long projectId, ProjectStatus status) {
        projectMapper.update(null, Wrappers.<StoryProject>lambdaUpdate().eq(StoryProject::getId, projectId)
                .set(StoryProject::getStatus, status));
    }

    private void requireEditableProject(StoryProject project) {
        if (project.getStatus() == ProjectStatus.GENERATING || project.getStatus() == ProjectStatus.DONE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "项目已进入媒体阶段");
        }
    }

    private void logTask(long projectId, Long shotId, StepType type, long started, String status, String detail) {
        GenTaskLog log = new GenTaskLog();
        log.setProjectId(projectId);
        log.setShotId(shotId);
        log.setStepType(type);
        log.setStatus(status);
        log.setIsReused(false);
        log.setCostMs(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        log.setErrorMsg(detail);
        logMapper.insert(log);
    }

    private static StoryboardResponseDTO response(long projectId, ProjectStatus status, int rounds, boolean fallback,
                                                   List<ValidationError> errors, List<StoryShot> shots) {
        return new StoryboardResponseDTO(Long.toString(projectId), status, shots.size(), rounds, fallback, errors,
                shots.stream().map(ShotResponse::from).toList());
    }

    private static ShotDraftDTO draftOf(StoryShot shot) {
        return new ShotDraftDTO(shot.getShotIndex(), shot.getNarrationText(), shot.getImagePrompt(), shot.getCameraMotion());
    }

    private static boolean repairField(List<ValidationError> errors, String field) {
        return errors.stream().anyMatch(error -> error.field().equals(field));
    }

    private static String textForStorage(String value) {
        return ShotValidator.fitsTextColumn(value) ? value : "";
    }

    private static boolean hasGlobalErrors(List<ValidationError> errors) {
        return errors.stream().anyMatch(error -> error.shotIndex() == null);
    }

    private static String validationStatus(List<ValidationError> errors) {
        return errors.isEmpty() ? "SUCCESS" : "VALIDATION_ERROR";
    }

    private static String describe(List<ValidationError> errors) {
        if (errors.isEmpty()) {
            return null;
        }
        return errors.stream().limit(20)
                .map(error -> (error.shotIndex() == null ? "" : "第 " + error.shotIndex() + " 镜 ") + error.reason())
                .collect(Collectors.joining("；"));
    }

    private record SplitAttempt(List<ShotDraftDTO> shots, List<ValidationError> errors) {
    }
}
