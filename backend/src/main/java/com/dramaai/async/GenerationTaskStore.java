package com.dramaai.async;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Repository
@ConditionalOnProperty(name = "dramaai.async.enabled", havingValue = "true")
class GenerationTaskStore {
    record Dispatch(TaskMessage message, boolean parallel, boolean canceled) {
    }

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
                INSERT INTO media_generation_task (task_id, project_id, target_shot_id, active_project_id, plan, dispatch_after)
                VALUES (?, ?, ?, ?, ?, IF(?, NULL, CURRENT_TIMESTAMP(3)))
                """, task.id(), task.projectId(), task.targetShotId(), task.projectId(), encode(task.plan()),
                task.plan().parallel());
        if (task.plan().parallel()) {
            for (int index = 0; index <= task.concatIndex(); index += GenerationWork.SHOT_STEP_COUNT) {
                boolean concat = index == task.concatIndex();
                jdbc.update("""
                        INSERT INTO media_generation_work (task_id, work_index, message_index, status, dispatch_after)
                        VALUES (?, ?, ?, ?, IF(?, NULL, CURRENT_TIMESTAMP(3)))
                        """, task.id(), index, index, concat ? "PENDING" : "QUEUED", concat);
            }
        }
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

    List<Dispatch> ready() {
        return jdbc.query("""
                (SELECT task_id, cursor_index AS message_index, dispatch_after, FALSE AS parallel_work, FALSE AS canceled
                 FROM media_generation_task WHERE dispatch_after <= CURRENT_TIMESTAMP(3) ORDER BY dispatch_after LIMIT 32)
                UNION ALL
                (SELECT w.task_id, w.message_index, w.dispatch_after, TRUE AS parallel_work,
                        t.active_project_id IS NULL AS canceled
                 FROM media_generation_work w JOIN media_generation_task t ON t.task_id = w.task_id
                 WHERE w.dispatch_after <= CURRENT_TIMESTAMP(3)
                 ORDER BY w.dispatch_after LIMIT 32)
                ORDER BY dispatch_after LIMIT 32
                """, (row, index) -> new Dispatch(new TaskMessage(row.getString("task_id"), row.getInt("message_index")),
                row.getBoolean("parallel_work"), row.getBoolean("canceled")));
    }

    void dispatched(Dispatch dispatch, boolean sent) {
        TaskMessage message = dispatch.message();
        if (dispatch.parallel()) {
            jdbc.update("""
                    UPDATE media_generation_work
                    SET dispatch_after = IF(?, NULL, DATE_ADD(CURRENT_TIMESTAMP(3), INTERVAL 5 SECOND)),
                        status = IF(? AND status = 'QUEUED', 'RUNNING', status)
                    WHERE task_id = ? AND work_index = ? AND message_index = ? AND dispatch_after IS NOT NULL
                    """, sent, sent && !dispatch.canceled(), message.taskId(), workIndex(message.index()), message.index());
            if (sent && !dispatch.canceled() && message.index() % GenerationWork.SHOT_STEP_COUNT == 0) {
                jdbc.update("UPDATE media_generation_task SET status = 'RUNNING' WHERE task_id = ? AND status = 'QUEUED'",
                        message.taskId());
            }
            return;
        }
        jdbc.update("""
                UPDATE media_generation_task SET dispatch_after = IF(?, NULL, DATE_ADD(CURRENT_TIMESTAMP(3), INTERVAL 5 SECOND))
                WHERE task_id = ? AND cursor_index = ? AND dispatch_after IS NOT NULL
                """, sent, message.taskId(), message.index());
    }

    boolean lockDispatch(TaskMessage message) {
        return !jdbc.queryForList("""
                SELECT work_index FROM media_generation_work
                WHERE task_id = ? AND work_index = ? AND message_index = ? AND dispatch_after <= CURRENT_TIMESTAMP(3)
                FOR UPDATE SKIP LOCKED
                """, Integer.class, message.taskId(), workIndex(message.index()), message.index()).isEmpty();
    }

    GenerationWork lockWork(TaskMessage message) {
        return jdbc.query(WORK_SELECT + " WHERE task_id = ? AND work_index = ? FOR UPDATE",
                GenerationTaskStore::readWork, message.taskId(), workIndex(message.index()))
                .stream().findFirst().orElse(null);
    }

    List<GenerationWork> work(String taskId) {
        return jdbc.query(WORK_SELECT + " WHERE task_id = ? ORDER BY work_index", GenerationTaskStore::readWork, taskId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    GenerationTask.Progress progress(long projectId, String taskId) {
        GenerationTask task = get(taskId);
        return task == null || task.projectId() != projectId ? null
                : task.plan().parallel() ? task.progress(work(taskId)) : task.progress();
    }

    void updateWork(String taskId, GenerationWork work, boolean dispatch) {
        jdbc.update("""
                UPDATE media_generation_work SET message_index = ?, completed_mask = ?, failed_mask = ?, status = ?,
                    retry_count = ?, error_msg = ?, dispatch_after = IF(?, CURRENT_TIMESTAMP(3), NULL)
                WHERE task_id = ? AND work_index = ?
                """, work.messageIndex(), work.completedMask(), work.failedMask(), work.status(), work.retryCount(),
                work.error(), dispatch, taskId, work.index());
    }

    void queueConcat(GenerationTask task) {
        jdbc.update("""
                UPDATE media_generation_work SET status = 'QUEUED', dispatch_after = CURRENT_TIMESTAMP(3)
                WHERE task_id = ? AND work_index = ? AND status = 'PENDING'
                """, task.id(), task.concatIndex());
    }

    void summarize(GenerationTask task, List<GenerationWork> work, String status, String error) {
        int completed = work.stream().mapToInt(item -> Integer.bitCount(item.completedMask())).sum();
        int retries = work.stream().mapToInt(GenerationWork::retryCount).max().orElse(0);
        boolean terminal = "FAILED".equals(status) || "DONE".equals(status);
        jdbc.update("""
                UPDATE media_generation_task SET cursor_index = ?, status = ?, error_msg = ?, retry_count = ?,
                    active_project_id = ? WHERE task_id = ?
                """, completed, status, error, retries, terminal ? null : task.projectId(), task.id());
    }

    private static final String WORK_SELECT = """
            SELECT work_index, message_index, completed_mask, failed_mask, status, retry_count, error_msg
            FROM media_generation_work
            """;

    private static GenerationWork readWork(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new GenerationWork(row.getInt("work_index"), row.getInt("message_index"), row.getInt("completed_mask"),
                row.getInt("failed_mask"), row.getString("status"), row.getInt("retry_count"), row.getString("error_msg"));
    }

    private static int workIndex(int messageIndex) {
        return messageIndex - messageIndex % GenerationWork.SHOT_STEP_COUNT;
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
