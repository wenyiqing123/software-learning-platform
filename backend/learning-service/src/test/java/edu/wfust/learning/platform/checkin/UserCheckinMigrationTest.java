package edu.wfust.learning.platform.checkin;

import edu.wfust.learning.platform.cache.RedisKeys;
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
import java.sql.Date;
import java.sql.Statement;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 校验 V25 每日签到与学习徽章迁移脚本（H2 MySQL 模式）与相关 Redis 缓存键生成规则。
 */
class UserCheckinMigrationTest {

    @Test
    void v25MigrationCreatesTablesEnforcesUniqueAndCascadeConstraints() throws Exception {
        String dbName = "v25_checkin_it_" + UUID.randomUUID().toString().replace("-", "");
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + dbName
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                CREATE TABLE sys_user (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    username VARCHAR(60) NOT NULL,
                    display_name VARCHAR(80) NOT NULL
                )""");
            stmt.execute("INSERT INTO sys_user (id, username, display_name) VALUES (7, 'stu7', '测试学生')");
            stmt.execute("INSERT INTO sys_user (id, username, display_name) VALUES (8, 'stu8', '另一学生')");
        }

        Path migrationDir = Files.createTempDirectory("flyway-v25-test");
        try {
            try (InputStream in = getClass().getResourceAsStream("/db/migration/V25__user_checkin_and_badges.sql")) {
                assertThat(in).as("V25 migration script must exist on classpath").isNotNull();
                String v25Sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                Files.writeString(migrationDir.resolve("V25__user_checkin_and_badges.sql"), v25Sql, StandardCharsets.UTF_8);
            }

            Flyway flyway = Flyway.configure()
                    .dataSource(dataSource)
                    .locations("filesystem:" + migrationDir.toAbsolutePath().toString().replace("\\", "/"))
                    .baselineVersion("24")
                    .baselineOnMigrate(true)
                    .load();

            int applied = flyway.migrate().migrationsExecuted;
            assertThat(applied).isEqualTo(1);

            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            List<String> tableNames = jdbc.queryForList(
                    "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_SCHEMA) = LOWER(SCHEMA())",
                    String.class);
            assertThat(tableNames)
                    .map(String::toLowerCase)
                    .contains("user_checkin_profile", "user_checkin_log", "user_checkin_badge");

            Date today = Date.valueOf("2026-12-31");

            // 1. 三张表均支持合法写入
            jdbc.update("""
                    INSERT INTO user_checkin_profile
                        (user_id, total_points, total_checkin_days, total_qualified_days, current_streak, longest_streak, last_checkin_date)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""",
                    7L, 15, 1, 1, 1, 1, today);
            jdbc.update("""
                    INSERT INTO user_checkin_log
                        (user_id, checkin_date, source, study_qualified, qualified_reason, points_earned, bonus_points)
                    VALUES (?, ?, ?, ?, ?, ?, ?)""",
                    7L, today, "AUTO_STUDY", true, "QUIZ", 5, 10);
            jdbc.update("""
                    INSERT INTO user_checkin_badge (user_id, badge_code)
                    VALUES (?, ?)""",
                    7L, "FIRST_CHECKIN");

            // 另一用户同一天、同一徽章允许写入
            jdbc.update("""
                    INSERT INTO user_checkin_log (user_id, checkin_date, source)
                    VALUES (?, ?, ?)""",
                    8L, today, "MANUAL");
            jdbc.update("""
                    INSERT INTO user_checkin_badge (user_id, badge_code)
                    VALUES (?, ?)""",
                    8L, "FIRST_CHECKIN");

            assertThat(jdbc.queryForObject("SELECT total_points FROM user_checkin_profile WHERE user_id = 7", Integer.class))
                    .isEqualTo(15);
            assertThat(jdbc.queryForObject("SELECT study_qualified FROM user_checkin_log WHERE user_id = 8", Boolean.class))
                    .isFalse();
            assertThat(jdbc.queryForObject("SELECT bonus_points FROM user_checkin_log WHERE user_id = 8", Integer.class))
                    .isEqualTo(0);

            // 2. 唯一键约束：user_checkin_log(user_id, checkin_date)
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO user_checkin_log (user_id, checkin_date, source)
                    VALUES (?, ?, ?)""",
                    7L, today, "MANUAL"))
                    .isInstanceOf(DataIntegrityViolationException.class);

            // 3. 唯一键约束：user_checkin_badge(user_id, badge_code)
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO user_checkin_badge (user_id, badge_code)
                    VALUES (?, ?)""",
                    7L, "FIRST_CHECKIN"))
                    .isInstanceOf(DataIntegrityViolationException.class);

            // 4. 外键级联删除：删除 sys_user 行同时删除 3 张子表中该用户记录，不影响其他用户
            jdbc.update("DELETE FROM sys_user WHERE id = 7");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_checkin_profile WHERE user_id = 7", Integer.class))
                    .isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_checkin_log WHERE user_id = 7", Integer.class))
                    .isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_checkin_badge WHERE user_id = 7", Integer.class))
                    .isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_checkin_log WHERE user_id = 8", Integer.class))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_checkin_badge WHERE user_id = 8", Integer.class))
                    .isEqualTo(1);
        } finally {
            try (var stream = Files.walk(migrationDir)) {
                stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (Exception ignored) {
                    }
                });
            }
        }
    }

    @Test
    void redisKeysGenerateVersionedCheckinKeysWithSlpPrefix() {
        assertThat(RedisKeys.userCheckinVersion(7L)).isEqualTo("slp:ver:checkin:7");
        assertThat(RedisKeys.checkinSummary(7L, null, "2026-12")).isEqualTo("slp:checkin:summary:7:v0:2026-12");
        assertThat(RedisKeys.checkinSummary(7L, "   ", " 2026-12 ")).isEqualTo("slp:checkin:summary:7:v0:2026-12");
        assertThat(RedisKeys.checkinSummary(7L, "abc123", "2026-12")).isEqualTo("slp:checkin:summary:7:abc123:2026-12");
    }
}
