-- V21: 错题 AI+三元组归因分析缓存与验证式消错凭证表（兼容 MySQL 8 与 H2 MySQL 模式）
CREATE TABLE wrong_question_analysis (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    question_id BIGINT NOT NULL,
    last_wrong_option VARCHAR(128) NOT NULL DEFAULT '',
    error_type VARCHAR(64) NOT NULL,
    root_cause TEXT NOT NULL,
    concept_contrast TEXT NOT NULL,
    related_triples_json TEXT NOT NULL,
    remediation_steps_json TEXT NOT NULL,
    source VARCHAR(32) NOT NULL DEFAULT 'RULE_FALLBACK',
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_wq_analysis_user_q_opt (user_id, question_id, last_wrong_option),
    KEY idx_wq_analysis_user_question (user_id, question_id),
    CONSTRAINT fk_wq_analysis_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE,
    CONSTRAINT fk_wq_analysis_question FOREIGN KEY (question_id) REFERENCES quiz_question(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE wrong_question_remediation_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    source_question_id BIGINT NOT NULL,
    attempt_question_id BIGINT NOT NULL,
    attempt_id BIGINT NULL,
    verification_mode VARCHAR(32) NOT NULL,
    is_correct BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_wq_rem_user_source (user_id, source_question_id, is_correct),
    KEY idx_wq_rem_attempt (attempt_id),
    CONSTRAINT fk_wq_rem_user FOREIGN KEY (user_id) REFERENCES sys_user(id) ON DELETE CASCADE,
    CONSTRAINT fk_wq_rem_source_q FOREIGN KEY (source_question_id) REFERENCES quiz_question(id) ON DELETE CASCADE,
    CONSTRAINT fk_wq_rem_attempt_q FOREIGN KEY (attempt_question_id) REFERENCES quiz_question(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
