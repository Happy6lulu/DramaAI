package com.dramaai.dto;

import com.dramaai.entity.GenTaskLog;
import com.dramaai.enums.StepType;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public record TaskLogResponse(
        String id,
        String projectId,
        String shotId,
        StepType stepType,
        String externalTaskId,
        String status,
        boolean isReused,
        long costMs,
        String errorMsg,
        LocalDateTime createdAt,
        String timestamp,
        String shotLabel,
        String step,
        long durationMs,
        String message
) {
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static TaskLogResponse from(GenTaskLog log, Integer shotIndex) {
        Long shotId = log.getShotId();
        String shotLabel = "全局";
        if (shotId != null) {
            shotLabel = shotIndex == null ? "镜头 ID " + shotId : "Shot #" + shotIndex;
        }

        String step = switch (log.getStepType()) {
            case LLM_SPLIT, LLM_REPAIR -> "LLM";
            case FFMPEG_SHOT, FFMPEG_CONCAT -> "FFMPEG";
            case TTS, IMAGE -> log.getStepType().name();
        };

        return new TaskLogResponse(log.getId().toString(), log.getProjectId().toString(),
                shotId == null ? null : shotId.toString(), log.getStepType(), log.getExternalTaskId(),
                log.getStatus(), Boolean.TRUE.equals(log.getIsReused()), log.getCostMs(), log.getErrorMsg(),
                log.getCreatedAt(), log.getCreatedAt().format(DISPLAY_TIME), shotLabel, step, log.getCostMs(),
                log.getErrorMsg() == null ? "" : log.getErrorMsg());
    }
}
