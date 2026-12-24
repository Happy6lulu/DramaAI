package com.dramaai.llm;

import com.dramaai.dto.ShotResponse;
import com.dramaai.enums.ProjectStatus;

import java.util.List;

public record StoryboardResponseDTO(String projectId, ProjectStatus projectStatus, int totalShots,
                                    int repairRounds, boolean fallbackApplied,
                                    List<ValidationError> remainingErrors, List<ShotResponse> shots) {
}
