CREATE TABLE IF NOT EXISTS media_generation_work (
    task_id CHAR(36) NOT NULL,
    work_index INT NOT NULL,
    message_index INT NOT NULL,
    completed_mask INT NOT NULL DEFAULT 0,
    failed_mask INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'QUEUED',
    retry_count INT NOT NULL DEFAULT 0,
    error_msg TEXT,
    dispatch_after DATETIME(3),
    PRIMARY KEY (task_id, work_index),
    KEY idx_generation_work_dispatch (dispatch_after),
    CONSTRAINT fk_generation_work_task FOREIGN KEY (task_id) REFERENCES media_generation_task (task_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
