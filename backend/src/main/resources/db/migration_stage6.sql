CREATE TABLE IF NOT EXISTS media_generation_task (
    task_id CHAR(36) NOT NULL,
    project_id BIGINT NOT NULL,
    target_shot_id BIGINT,
    active_project_id BIGINT,
    plan JSON NOT NULL,
    cursor_index INT NOT NULL DEFAULT 0,
    retry_count INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'QUEUED',
    error_msg TEXT,
    dispatch_after DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (task_id),
    UNIQUE KEY uk_generation_active_project (active_project_id),
    KEY idx_generation_dispatch (dispatch_after),
    CONSTRAINT fk_generation_project FOREIGN KEY (project_id) REFERENCES story_project (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
