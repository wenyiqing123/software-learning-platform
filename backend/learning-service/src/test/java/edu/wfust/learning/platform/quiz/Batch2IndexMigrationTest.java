package edu.wfust.learning.platform.quiz;

import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 校验 V23 可靠性索引迁移脚本在 H2 MySQL 兼容模式下的可执行性、NULL 消息容忍度与唯一去重约束。
 */
class Batch2IndexMigrationTest {

    @Test
    void v23MigrationCreatesIndexesAndEnforcesUniqueNonNullStudentMessage() throws Exception {
        String dbName = "v23_idx_it_" + UUID.randomUUID().toString().replace("-", "");
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + dbName + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                CREATE TABLE sys_user (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    username VARCHAR(60) NOT NULL,
                    display_name VARCHAR(80) NOT NULL
                )""");
            stmt.execute("""
                CREATE TABLE ai_session (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    title VARCHAR(120) NOT NULL
                )""");
            stmt.execute("""
                CREATE TABLE learning_event (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    event_id CHAR(36) NOT NULL,
                    user_id BIGINT NOT NULL,
                    event_type VARCHAR(40) NOT NULL,
                    payload_json JSON NOT NULL,
                    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    published_at TIMESTAMP(6) NULL,
                    processed_at TIMESTAMP(6) NULL
                )""");
            stmt.execute("INSERT INTO sys_user (id, username, display_name) VALUES (1, 'stu1', '张同学')");
            stmt.execute("INSERT INTO ai_session (id, user_id, title) VALUES (10, 1, '测试会话')");
        }

        Path migrationDir = Files.createTempDirectory("flyway-v23-test");
        try {
            copyMigration("/db/migration/V19__tutor_unresolved_questions.sql", migrationDir.resolve("V19__tutor_unresolved_questions.sql"));
            copyMigration("/db/migration/V23__batch2_reliability_indexes.sql", migrationDir.resolve("V23__batch2_reliability_indexes.sql"));

            Flyway flyway = Flyway.configure()
                    .dataSource(dataSource)
                    .locations("filesystem:" + migrationDir.toAbsolutePath().toString().replace("\\", "/"))
                    .baselineVersion("18")
                    .baselineOnMigrate(true)
                    .load();

            int applied = flyway.migrate().migrationsExecuted;
            assertThat(applied).isEqualTo(2);

            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            List<String> eventIndexes = jdbc.queryForList(
                    "SELECT INDEX_NAME FROM INFORMATION_SCHEMA.INDEXES WHERE TABLE_NAME = 'LEARNING_EVENT'",
                    String.class);
            assertThat(eventIndexes).anyMatch(name -> "IDX_LEARNING_EVENT_PUB_ID".equalsIgnoreCase(name));

            List<String> tuqIndexes = jdbc.queryForList(
                    "SELECT INDEX_NAME FROM INFORMATION_SCHEMA.INDEXES WHERE TABLE_NAME = 'TUTOR_UNRESOLVED_QUESTION'",
                    String.class);
            assertThat(tuqIndexes).anyMatch(name -> "IDX_TUQ_STATUS_REPLIED".equalsIgnoreCase(name));
            assertThat(tuqIndexes).anyMatch(name -> "UK_TUQ_STUDENT_MESSAGE".equalsIgnoreCase(name));

            // 允许同一学生多条手工提交工单（tutor_message_id IS NULL）
            jdbc.update("INSERT INTO tutor_unresolved_question (student_id, tutor_message_id, question_text) VALUES (1, NULL, '手工问题1')");
            jdbc.update("INSERT INTO tutor_unresolved_question (student_id, tutor_message_id, question_text) VALUES (1, NULL, '手工问题2')");

            // 同学生同非空 tutor_message_id 必须受唯一索引拦截
            jdbc.update("INSERT INTO tutor_unresolved_question (student_id, tutor_session_id, tutor_message_id, question_text) VALUES (1, 10, 5001, '助教问题')");
            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO tutor_unresolved_question (student_id, tutor_session_id, tutor_message_id, question_text) VALUES (1, 10, 5001, '助教重复问题')"))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            try (var stream = Files.walk(migrationDir)) {
                stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) { }
                });
            }
        }
    }

    private void copyMigration(String resourcePath, Path target) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(resourcePath)) {
            assertThat(in).as("Migration script must exist: " + resourcePath).isNotNull();
            Files.writeString(target, new String(in.readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        }
    }
}
