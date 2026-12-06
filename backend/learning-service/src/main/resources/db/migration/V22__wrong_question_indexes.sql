-- V22: 为错题归因分析与消错凭证补充联合查询索引，优化教师看板与个人学习报告聚合性能
CREATE INDEX idx_wq_analysis_q_updated ON wrong_question_analysis (question_id, updated_at, id);
CREATE INDEX idx_wq_rem_user_created ON wrong_question_remediation_log (user_id, created_at);
