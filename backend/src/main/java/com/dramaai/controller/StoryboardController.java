package com.dramaai.controller;

import com.dramaai.dto.Result;
import com.dramaai.enums.ProjectStatus;
import com.dramaai.llm.ShotRepairResponseDTO;
import com.dramaai.llm.StoryboardResponseDTO;
import com.dramaai.llm.ValidationError;
import com.dramaai.workflow.StoryboardWorkflow;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}")
@RequiredArgsConstructor
public class StoryboardController {
    private static final String INVALID_ID = "路径 ID 必须是正整数";
    private final StoryboardWorkflow workflow;

    @PostMapping("/storyboard/generate")
    public ResponseEntity<Result<StoryboardResponseDTO>> generate(@PathVariable @Positive(message = INVALID_ID) long projectId) {
        StoryboardResponseDTO result = workflow.generateStoryboard(projectId);
        if (result.projectStatus() == ProjectStatus.FAILED) {
            String reason = result.remainingErrors().stream().filter(error -> error.shotIndex() == null)
                    .findFirst().map(ValidationError::reason).orElse("分镜拆解失败");
            return ResponseEntity.unprocessableEntity()
                    .body(new Result<>(HttpStatus.UNPROCESSABLE_ENTITY.value(), reason, result));
        }
        return ResponseEntity.ok(Result.success(result));
    }

    @PostMapping("/shots/{shotId}/repair")
    public Result<ShotRepairResponseDTO> repair(@PathVariable @Positive(message = INVALID_ID) long projectId,
                                                @PathVariable @Positive(message = INVALID_ID) long shotId) {
        return Result.success(workflow.repairShot(projectId, shotId));
    }
}
