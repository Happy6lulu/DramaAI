package com.dramaai.dto;

import com.dramaai.enums.StepType;

public record StepMetrics(StepType stepType, long totalCount, long executedCount, long reusedCount,
                          long failedCount, long totalCostMs, double reuseRate) {
}
