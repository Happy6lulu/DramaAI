package com.dramaai.dto;

import com.dramaai.enums.ProjectStatus;
import com.dramaai.enums.StepType;

import java.util.List;

public record GenerationResponse(ProjectStatus projectStatus, long totalDurationMs, String finalVideoUrl,
                                 int executedSteps, int reusedSteps, List<FailedShot> failedShots, String concatError) {
    public record FailedShot(String shotId, int shotIndex, StepType stepType, String externalTaskId, String errorMsg) {
    }
}
