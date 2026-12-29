package com.dramaai.async;

import com.dramaai.enums.StepType;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

record GenerationTask(String id, long projectId, Long targetShotId, Plan plan, int cursor, String status,
                      int retryCount, String error) {
    record ShotVersion(long id, int version) {
    }

    record Step(Long shotId, StepType type) {
    }

    record Plan(List<ShotVersion> versions, List<Step> steps, boolean parallel) {
        Plan(List<ShotVersion> versions, List<Step> steps) {
            this(versions, steps, false);
        }
    }

    public record Progress(String taskId, String projectId, String status, int completedSteps, int totalSteps,
                           int percent, int retryCount, String error, List<StepProgress> steps) {
        public boolean terminal() {
            return "DONE".equals(status) || "FAILED".equals(status);
        }
    }

    public record StepProgress(String shotId, StepType stepType, String status) {
    }

    boolean accepts(int index) {
        return cursor == index && !terminal();
    }

    boolean terminal() {
        return "DONE".equals(status) || "FAILED".equals(status);
    }

    Progress progress() {
        List<StepProgress> progress = new ArrayList<>();
        for (int index = 0; index < plan.steps.size(); index++) {
            var step = plan.steps.get(index);
            String stepStatus = index < cursor ? "DONE" : index == cursor ? status : terminal() ? "SKIPPED" : "PENDING";
            progress.add(new StepProgress(Objects.toString(step.shotId(), null), step.type(), stepStatus));
        }
        int total = plan.steps.size();
        return new Progress(id, Long.toString(projectId), status, cursor, total, cursor * 100 / total,
                retryCount, error, List.copyOf(progress));
    }

    Progress progress(List<GenerationWork> work) {
        if (!plan.parallel()) {
            return progress();
        }
        var steps = new ArrayList<StepProgress>();
        for (var item : work) {
            int size = item.index() == concatIndex() ? 1 : GenerationWork.SHOT_STEP_COUNT;
            for (int offset = 0; offset < size; offset++) {
                var step = plan.steps().get(item.index() + offset);
                steps.add(new StepProgress(Objects.toString(step.shotId(), null), step.type(),
                        item.stepStatus(offset, terminal())));
            }
        }
        int total = plan.steps().size();
        return new Progress(id, Long.toString(projectId), status, cursor, total,
                cursor * 100 / total, retryCount, error, List.copyOf(steps));
    }

    int concatIndex() {
        return plan.steps().size() - 1;
    }
}
