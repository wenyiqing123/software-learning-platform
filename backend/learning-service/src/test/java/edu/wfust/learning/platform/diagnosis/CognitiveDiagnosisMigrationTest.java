package edu.wfust.learning.platform.diagnosis;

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

/**
 * 验证从 V19 基线平滑升级至 V20 认知诊断与费曼评估沉淀表结构。
 */
class CognitiveDiagnosisMigrationTest {

    @Test
    void migrationFromV19CreatesDiagnosisTablesAndSupportsDefaults() throws Exception {
        String dbName = "cd_v20_migration_" + UUID.randomUUID().toString().replace("-", "");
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
                CREATE TABLE course (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  code VARCHAR(40) NOT NULL,
                  name VARCHAR(120) NOT NULL
                )""");
            stmt.execute("""
                CREATE TABLE knowledge_point (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  course_id BIGINT NOT NULL,
                  name VARCHAR(160) NOT NULL
                )""");
            stmt.execute("INSERT INTO sys_user (id, username, display_name) VALUES (1, 'stu1', '李同学')");
            stmt.execute("INSERT INTO course (id, code, name) VALUES (1, 'SE-2026', '软件工程')");
            stmt.execute("INSERT INTO knowledge_point (id, course_id, name) VALUES (10, 1, '需求分析')");
        }

        Path migrationDir = Files.createTempDirectory("flyway-v20-test");
        try {
            try (InputStream in = getClass().getResourceAsStream("/db/migration/V20__cognitive_diagnosis_closed_loop.sql")) {
                assertThat(in).as("V20 migration script must exist on classpath").isNotNull();
                String v20Sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                Files.writeString(migrationDir.resolve("V20__cognitive_diagnosis_closed_loop.sql"), v20Sql, StandardCharsets.UTF_8);
            }

            Flyway flyway = Flyway.configure()
                    .dataSource(dataSource)
                    .locations("filesystem:" + migrationDir.toAbsolutePath().toString().replace("\\", "/"))
                    .baselineVersion("19")
                    .baselineOnMigrate(true)
                    .load();

            int applied = flyway.migrate().migrationsExecuted;
            assertThat(applied).isEqualTo(1);

            try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
                stmt.execute("""
                    INSERT INTO feynman_diagnosis_record (user_id, knowledge_point_id, covered_count, missing_count, misconception_count, comprehension_score)
                    VALUES (1, 10, 3, 1, 0, 75.00)
                    """);
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT id, user_id, knowledge_point_id, comprehension_score, created_at FROM feynman_diagnosis_record")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getLong("user_id")).isEqualTo(1L);
                    assertThat(rs.getBigDecimal("comprehension_score").doubleValue()).isEqualTo(75.0);
                    assertThat(rs.getTimestamp("created_at")).isNotNull();
                }

                stmt.execute("""
                    INSERT INTO cognitive_diagnosis_cycle (user_id, course_id, profile_type, initial_state_json, recommended_path_json, guidance_json)
                    VALUES (1, 1, 'FOUNDATION_WEAK', '[]', '[]', '{}')
                    """);
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT id, status, threshold_score, resolved_weak_count, created_at, updated_at FROM cognitive_diagnosis_cycle")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("status")).isEqualTo("ACTIVE");
                    assertThat(rs.getBigDecimal("threshold_score").doubleValue()).isEqualTo(60.0);
                    assertThat(rs.getInt("resolved_weak_count")).isZero();
                    assertThat(rs.getTimestamp("created_at")).isNotNull();
                    assertThat(rs.getTimestamp("updated_at")).isNotNull();
                }

                stmt.execute("""
                    UPDATE cognitive_diagnosis_cycle
                    SET status = 'COMPLETED', rediagnosis_state_json = '[{"knowledgePointId":10,"outcome":"RESOLVED"}]',
                        average_gain = 18.50, resolved_weak_count = 1, rediagnosed_at = CURRENT_TIMESTAMP
                    WHERE user_id = 1
                    """);
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT status, average_gain, resolved_weak_count, rediagnosed_at FROM cognitive_diagnosis_cycle WHERE user_id = 1")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("status")).isEqualTo("COMPLETED");
                    assertThat(rs.getBigDecimal("average_gain").doubleValue()).isEqualTo(18.5);
                    assertThat(rs.getInt("resolved_weak_count")).isEqualTo(1);
                    assertThat(rs.getTimestamp("rediagnosed_at")).isNotNull();
                }
            }
        } finally {
            Files.walk(migrationDir)
                    .sorted((a, b) -> b.compareTo(a))
                    .forEach(p -> p.toFile().delete());
        }
    }
}
