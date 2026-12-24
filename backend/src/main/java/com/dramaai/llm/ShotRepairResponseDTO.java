package com.dramaai.llm;

import com.dramaai.dto.ShotResponse;

import java.util.List;

public record ShotRepairResponseDTO(ShotResponse shot, List<ValidationError> remainingErrors) {
}
