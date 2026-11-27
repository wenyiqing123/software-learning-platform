package edu.wfust.learning.platform.tutor;

import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TutorUnresolvedQuestionMigrationTest {

    @Test
    void migrationFromV18CreatesUnresolvedQuestionTableAndSupportsDefaults() throws Exception {
        String dbName = "tuq_migration_" + UUID.randomUUID().toString().replace("-", "");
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
            stmt.execute("INSERT INTO sys_user (id, username, display_name) VALUES (1, 'stu1', '张同学'), (2, 'teacher1', '王老师')");
            stmt.execute("INSERT INTO ai_session (id, user_id, title) VALUES (10, 1, '测试会话')");
        }

        Path migrationDir = Files.createTempDirectory("flyway-v19-test");
        try {
            try (InputStream in = getClass().getResourceAsStream("/db/migration/V19__tutor_unresolved_questions.sql")) {
                assertThat(in).as("V19 migration script must exist on classpath").isNotNull();
                String v19Sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                Files.writeString(migrationDir.resolve("V19__tutor_unresolved_questions.sql"), v19Sql, StandardCharsets.UTF_8);
            }

            Flyway flyway = Flyway.configure()
                    .dataSource(dataSource)
                    .locations("filesystem:" + migrationDir.toAbsolutePath().toString().replace("\\", "/"))
                    .baselineVersion("18")
                    .baselineOnMigrate(true)
                    .load();

            int applied = flyway.migrate().migrationsExecuted;
            assertThat(applied).isEqualTo(1);

            try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
                stmt.execute("""
                    INSERT INTO tutor_unresolved_question (student_id, tutor_session_id, tutor_message_id, question_text, ai_fallback_answer, knowledge_point_hint)
                    VALUES (1, 10, 88, '软件架构中的六边形架构如何结合领域驱动设计？', '图谱暂无该专题记录，可参考通用分层解耦原则。', '软件架构')
                    """);
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT id, student_id, status, student_read, created_at, updated_at FROM tutor_unresolved_question")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getLong("student_id")).isEqualTo(1L);
                    assertThat(rs.getString("status")).isEqualTo("PENDING");
                    assertThat(rs.getInt("student_read")).isZero();
                    assertThat(rs.getTimestamp("created_at")).isNotNull();
                    assertThat(rs.getTimestamp("updated_at")).isNotNull();
                }

                stmt.execute("""
                    UPDATE tutor_unresolved_question
                    SET status = 'RESOLVED', teacher_reply = '请重点梳理端口与适配器边界。', replied_by = 2, replied_at = CURRENT_TIMESTAMP
                    WHERE student_id = 1
                    """);
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT status, replied_by, teacher_reply FROM tutor_unresolved_question WHERE student_id = 1")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("status")).isEqualTo("RESOLVED");
                    assertThat(rs.getLong("replied_by")).isEqualTo(2L);
                    assertThat(rs.getString("teacher_reply")).contains("端口与适配器");
                }
            }
        } finally {
            try (var stream = Files.walk(migrationDir)) {
                stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) { }
                });
            }
        }
    }
}
