-- V20: 融合多源主观概念理解沉淀与认知诊断个性化路径闭环周期记录（兼容 MySQL 8 与 H2 MySQL 模式）
CREATE TABLE feynman_diagnosis_record (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    knowledge_point_id BIGINT NOT NULL,
    covered_count INT NOT NULL DEFAULT 0,
    missing_count INT NOT NULL DEFAULT 0,
    misconception_count INT NOT NULL DEFAULT 0,
    comprehension_score DECIMAL(5,2) NOT NULL DEFAULT 0.00,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_fdr_user_kp_created (user_id, knowledge_point_id, created_at),
    CONSTRAINT fk_fdr_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE,
    CONSTRAINT fk_fdr_knowledge_point FOREIGN KEY (knowledge_point_id) REFERENCES knowledge_point(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE cognitive_diagnosis_cycle (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    course_id BIGINT NOT NULL,
    profile_type VARCHAR(40) NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    threshold_score DECIMAL(5,2) NOT NULL DEFAULT 60.00,
    initial_state_json TEXT NOT NULL,
    recommended_path_json TEXT NOT NULL,
    guidance_json TEXT NOT NULL,
    rediagnosis_state_json TEXT NULL,
    average_gain DECIMAL(6,2) NULL,
    resolved_weak_count INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    rediagnosed_at TIMESTAMP(6) NULL,
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_cdc_user_course_status (user_id, course_id, status),
    KEY idx_cdc_course_profile (course_id, profile_type),
    CONSTRAINT fk_cdc_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE,
    CONSTRAINT fk_cdc_course FOREIGN KEY (course_id) REFERENCES course(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
