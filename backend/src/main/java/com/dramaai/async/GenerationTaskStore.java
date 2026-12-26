package com.dramaai.async;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@ConditionalOnProperty(name = "dramaai.async.enabled", havingValue = "true")
class GenerationTaskStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    GenerationTaskStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    GenerationTask get(String id) {
        return query("WHERE task_id = ?", id);
    }

    GenerationTask active(long projectId) {
        return query("WHERE active_project_id = ?", projectId);
    }

    private GenerationTask query(String where, Object parameter) {
        return jdbc.query("""
                SELECT task_id, project_id, target_shot_id, plan, cursor_index, status, retry_count, error_msg
                FROM media_generation_task
                """ + where, (row, index) -> new GenerationTask(row.getString("task_id"), row.getLong("project_id"),
                row.getObject("target_shot_id", Long.class), decode(row.getString("plan")), row.getInt("cursor_index"),
                row.getString("status"), row.getInt("retry_count"), row.getString("error_msg")), parameter)
                .stream().findFirst().orElse(null);
    }

    void insert(GenerationTask task) {
        jdbc.update("""
                INSERT INTO media_generation_task (task_id, project_id, target_shot_id, active_project_id, plan)
                VALUES (?, ?, ?, ?, ?)
                """, task.id(), task.projectId(), task.targetShotId(), task.projectId(), encode(task.plan()));
    }

    void completeStep(GenerationTask task) {
        boolean done = task.cursor() + 1 == task.plan().steps().size();
        jdbc.update("""
                UPDATE media_generation_task
                SET cursor_index = cursor_index + 1, status = ?, error_msg = NULL, retry_count = 0,
                    active_project_id = ?, dispatch_after = IF(?, NULL, CURRENT_TIMESTAMP(3))
                WHERE task_id = ?
                """, done ? "DONE" : "RUNNING", done ? null : task.projectId(), done, task.id());
    }

    void failStep(GenerationTask task, String error, int attempt, boolean terminal) {
        jdbc.update("""
                UPDATE media_generation_task
                SET status = ?, error_msg = ?, retry_count = GREATEST(retry_count, ?), active_project_id = ?,
                    dispatch_after = NULL
                WHERE task_id = ?
                """, terminal ? "FAILED" : "RETRYING", error, attempt, terminal ? null : task.projectId(), task.id());
    }

    List<TaskMessage> ready() {
        return jdbc.query("""
                SELECT task_id, cursor_index FROM media_generation_task
                WHERE dispatch_after <= CURRENT_TIMESTAMP(3) ORDER BY dispatch_after LIMIT 32
                """, (row, index) -> new TaskMessage(row.getString("task_id"), row.getInt("cursor_index")));
    }

    void dispatched(TaskMessage message, boolean sent) {
        jdbc.update("""
                UPDATE media_generation_task SET dispatch_after = IF(?, NULL, DATE_ADD(CURRENT_TIMESTAMP(3), INTERVAL 5 SECOND))
                WHERE task_id = ? AND cursor_index = ? AND dispatch_after IS NOT NULL
                """, sent, message.taskId(), message.index());
    }

    private String encode(GenerationTask.Plan plan) {
        try {
            return json.writeValueAsString(plan);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法保存媒体任务计划", exception);
        }
    }

    private GenerationTask.Plan decode(String value) {
        try {
            return json.readValue(value, GenerationTask.Plan.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法读取媒体任务计划", exception);
        }
    }
}
