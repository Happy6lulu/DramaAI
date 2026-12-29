package com.dramaai.async;

import com.dramaai.enums.StepType;

record GenerationWork(int index, int messageIndex, int completedMask, int failedMask, String status,
                      int retryCount, String error) {
    static final int SHOT_STEP_COUNT = 3;
    static final int ASSETS_MASK = 0b011;
    static final int VIDEO_MASK = 0b100;

    boolean terminal() {
        return "DONE".equals(status) || "FAILED".equals(status);
    }

    int remainingMask(boolean concat) {
        if (concat) {
            return 1;
        }
        return messageIndex == index ? ASSETS_MASK & ~completedMask : VIDEO_MASK;
    }

    static int bit(StepType step) {
        return switch (step) {
            case TTS, FFMPEG_CONCAT -> 1;
            case IMAGE -> 2;
            case FFMPEG_SHOT -> VIDEO_MASK;
            default -> throw new IllegalArgumentException("Unexpected media step " + step);
        };
    }

    String stepStatus(int offset, boolean taskTerminal) {
        int bit = 1 << offset;
        if ((completedMask & bit) != 0) {
            return "DONE";
        }
        if ((failedMask & bit) != 0) {
            return taskTerminal || terminal() ? "FAILED" : "RETRYING";
        }
        if (taskTerminal || terminal()) {
            return "SKIPPED";
        }
        boolean activePhase = messageIndex == index ? offset < 2 : offset == 2;
        return activePhase && "RUNNING".equals(status) ? "RUNNING" : "PENDING";
    }
}
