package com.dramaai.controller;

import com.dramaai.dto.GenerationResponse;
import com.dramaai.dto.Result;
import com.dramaai.workflow.GenerationWorkflow;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}")
@RequiredArgsConstructor
public class GenerationController {
    private static final String INVALID_ID = "路径 ID 必须是正整数";
    private final GenerationWorkflow workflow;

    @PostMapping("/video/generate")
    public Result<GenerationResponse> generate(@PathVariable @Positive(message = INVALID_ID) long projectId) {
        return Result.success(workflow.generateVideo(projectId));
    }

    @PostMapping("/shots/{shotId}/retry")
    public Result<GenerationResponse> retry(@PathVariable @Positive(message = INVALID_ID) long projectId,
                                            @PathVariable @Positive(message = INVALID_ID) long shotId) {
        return Result.success(workflow.retryShot(projectId, shotId));
    }
}
