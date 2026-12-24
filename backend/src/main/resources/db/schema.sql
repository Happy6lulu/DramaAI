CREATE TABLE IF NOT EXISTS story_project (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    title             VARCHAR(255) NOT NULL,
    novel_text        LONGTEXT     NOT NULL,
    style_anchor      TEXT         NOT NULL,
    character_anchor  TEXT         NOT NULL,
    status            VARCHAR(32)  NOT NULL DEFAULT 'DRAFT',
    final_video_url   VARCHAR(2048),
    total_duration_ms BIGINT       NOT NULL DEFAULT 0,
    created_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS story_shot (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    project_id        BIGINT       NOT NULL,
    shot_index        INT          NOT NULL,
    narration_text    TEXT         NOT NULL,
    image_prompt      TEXT         NOT NULL,
    camera_motion     VARCHAR(32)  NOT NULL,
    audio_url         VARCHAR(2048),
    audio_duration_ms BIGINT,
    subtitle_json     JSON,
    image_url         VARCHAR(2048),
    video_url         VARCHAR(2048),
    version           INT          NOT NULL DEFAULT 1,
    status            VARCHAR(32)  NOT NULL DEFAULT 'PENDING',
    created_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_story_shot_project_index (project_id, shot_index),
    CONSTRAINT fk_story_shot_project FOREIGN KEY (project_id) REFERENCES story_project (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS gen_task_log (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    project_id        BIGINT       NOT NULL,
    shot_id           BIGINT,
    step_type         VARCHAR(32)  NOT NULL,
    external_task_id  VARCHAR(255),
    status            VARCHAR(32)  NOT NULL,
    is_reused         TINYINT      NOT NULL DEFAULT 0,
    cost_ms           BIGINT       NOT NULL DEFAULT 0,
    error_msg         TEXT,
    created_at        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_gen_task_log_project_created (project_id, created_at DESC, id DESC),
    CONSTRAINT fk_gen_task_log_project FOREIGN KEY (project_id) REFERENCES story_project (id),
    CONSTRAINT fk_gen_task_log_shot FOREIGN KEY (shot_id) REFERENCES story_shot (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
