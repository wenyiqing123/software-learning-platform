-- V23: 补充第 2 批可靠性索引与未解决问题唯一去重约束（不修改 learning_note 既有列结构，保持 H2 与 MySQL 8 双兼容）
CREATE INDEX idx_learning_event_pub_id ON learning_event (published_at, id);
CREATE INDEX idx_tuq_status_replied ON tutor_unresolved_question (status, replied_at, id);
CREATE UNIQUE INDEX uk_tuq_student_message ON tutor_unresolved_question (student_id, tutor_message_id);
