package edu.wfust.learning.platform.course;

import edu.wfust.learning.platform.admin.AdminPayloads;
import edu.wfust.learning.platform.admin.QuestionPayloadValidator;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证从 V23 基线平滑升级至 V24 多学科图空间 3 迁移脚本（H2 MySQL 模式），
 * 且原 SE-2026-FALL 课程被零删除下线、9 门中文课程数据完整合法。
 */
class MultiSubjectSpace3MigrationTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Test
    void migrationFromV23SwitchesToNineChineseSubjectsInSpace3WithoutDeletingSeHistory() throws Exception {
        String dbName = "v24_multisubject_" + UUID.randomUUID().toString().replace("-", "");
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + dbName + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                CREATE TABLE course (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  code VARCHAR(40) NOT NULL,
                  name VARCHAR(120) NOT NULL,
                  term VARCHAR(40) NOT NULL,
                  description VARCHAR(500),
                  graph_space_id INT NOT NULL DEFAULT 1,
                  enabled BOOLEAN NOT NULL DEFAULT TRUE
                )""");
            stmt.execute("""
                CREATE TABLE teaching_dashboard_config (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  course_id BIGINT NOT NULL,
                  default_days INT NOT NULL DEFAULT 7,
                  enabled BOOLEAN NOT NULL DEFAULT TRUE
                )""");
            stmt.execute("""
                CREATE TABLE course_chapter (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  course_id BIGINT NOT NULL,
                  name VARCHAR(120) NOT NULL,
                  description VARCHAR(500),
                  sort_order INT NOT NULL DEFAULT 1
                )""");
            stmt.execute("""
                CREATE TABLE knowledge_point (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  course_id BIGINT NOT NULL,
                  chapter_id BIGINT NULL,
                  name VARCHAR(160) NOT NULL,
                  graph_entity VARCHAR(200) NOT NULL,
                  description VARCHAR(800),
                  prerequisites_json CLOB,
                  sort_order INT NOT NULL DEFAULT 1,
                  enabled BOOLEAN NOT NULL DEFAULT TRUE
                )""");
            stmt.execute("""
                CREATE TABLE course_study_section (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  course_id BIGINT NOT NULL,
                  chapter_id BIGINT NOT NULL,
                  knowledge_point_id BIGINT NOT NULL,
                  title VARCHAR(200) NOT NULL,
                  objectives_json CLOB NOT NULL,
                  content_json CLOB NOT NULL,
                  resources_json CLOB,
                  sort_order INT NOT NULL DEFAULT 1
                )""");
            stmt.execute("""
                CREATE TABLE quiz_question (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  course_id BIGINT NOT NULL,
                  knowledge_point_id BIGINT NOT NULL,
                  question_type VARCHAR(32) NOT NULL,
                  stem VARCHAR(1000) NOT NULL,
                  options_json CLOB NOT NULL,
                  answer_json CLOB NOT NULL,
                  explanation VARCHAR(2000),
                  difficulty INT NOT NULL DEFAULT 2,
                  source VARCHAR(64),
                  enabled BOOLEAN NOT NULL DEFAULT TRUE
                )""");
            stmt.execute("""
                CREATE TABLE quiz_option_diagnosis (
                  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                  question_id BIGINT NOT NULL,
                  option_key VARCHAR(32) NOT NULL,
                  knowledge_point_id BIGINT NOT NULL,
                  rationale VARCHAR(1000)
                )""");

            // 模拟 V23 存量软件工程课程与历史知识点
            stmt.execute("""
                INSERT INTO course (id, code, name, term, description, graph_space_id, enabled)
                VALUES (1, 'SE-2026-FALL', '软件工程（第3章）', '2026 秋季', '原课程保留记录', 1, TRUE)
                """);
            stmt.execute("INSERT INTO teaching_dashboard_config (course_id, default_days, enabled) VALUES (1, 7, TRUE)");
            stmt.execute("INSERT INTO course_chapter (id, course_id, name, description, sort_order) VALUES (1, 1, '第三章 可行性研究', '历史章节', 1)");
            stmt.execute("INSERT INTO knowledge_point (id, course_id, chapter_id, name, graph_entity, description, sort_order, enabled) VALUES (1, 1, 1, '需求分析', '需求分析', '历史知识点', 1, TRUE)");
        }

        Path migrationDir = Files.createTempDirectory("flyway-v24-test");
        try {
            try (InputStream in = getClass().getResourceAsStream("/db/migration/V24__multi_subject_space3_switch.sql")) {
                assertThat(in).as("V24 migration script must exist on classpath").isNotNull();
                String v24Content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                Files.writeString(migrationDir.resolve("V24__multi_subject_space3_switch.sql"), v24Content, StandardCharsets.UTF_8);
            }

            Flyway flyway = Flyway.configure()
                    .dataSource(dataSource)
                    .locations("filesystem:" + migrationDir.toAbsolutePath().toString().replace("\\", "/"))
                    .baselineVersion("23")
                    .baselineOnMigrate(true)
                    .load();

            int applied = flyway.migrate().migrationsExecuted;
            assertThat(applied).isEqualTo(1);

            try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
                // 1. 保留原软件工程课程且禁用，不删除其历史知识点
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT enabled, graph_space_id FROM course WHERE code = 'SE-2026-FALL'")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getBoolean("enabled")).isFalse();
                    assertThat(rs.getInt("graph_space_id")).isEqualTo(1);
                }
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT COUNT(*) FROM knowledge_point kp JOIN course c ON c.id = kp.course_id WHERE c.code = 'SE-2026-FALL'")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }

                // 2. 九门图空间 3 中文课程全部启用且配置完整
                List<String> expectedCodes = List.of(
                        "SUBJ-01-TESTING", "SUBJ-02-MYSQL", "SUBJ-03-JAVA",
                        "SUBJ-04-WEB", "SUBJ-05-PYTHON", "SUBJ-06-LINUX",
                        "SUBJ-07-NETWORK", "SUBJ-08-AI-RAG", "SUBJ-09-DSA"
                );
                List<String> actualCodes = new ArrayList<>();
                Map<Long, Long> kpCourseMap = new HashMap<>();
                Map<Long, List<Long>> prereqGraph = new HashMap<>();

                try (ResultSet rs = stmt.executeQuery(
                        "SELECT code, name, graph_space_id, enabled FROM course WHERE enabled = TRUE ORDER BY id")) {
                    while (rs.next()) {
                        actualCodes.add(rs.getString("code"));
                        assertThat(rs.getInt("graph_space_id")).isEqualTo(3);
                        assertThat(rs.getBoolean("enabled")).isTrue();
                        assertThat(rs.getString("name")).isNotBlank();
                    }
                }
                assertThat(actualCodes).containsExactlyInAnyOrderElementsOf(expectedCodes);

                // 3. 18 个章节、36 个启用知识点，先修 DAG 全部同课程且无环
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT COUNT(*) FROM course_chapter ch JOIN course c ON c.id = ch.course_id WHERE c.enabled = TRUE")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(18);
                }

                try (ResultSet rs = stmt.executeQuery(
                        "SELECT kp.id, kp.course_id, kp.prerequisites_json " +
                                "FROM knowledge_point kp JOIN course c ON c.id = kp.course_id " +
                                "WHERE c.enabled = TRUE AND kp.enabled = TRUE")) {
                    while (rs.next()) {
                        long id = rs.getLong("id");
                        long courseId = rs.getLong("course_id");
                        kpCourseMap.put(id, courseId);
                        String prereqJson = rs.getString("prerequisites_json");
                        List<Long> prereqs = prereqJson == null || prereqJson.isBlank()
                                ? List.of()
                                : objectMapper.readValue(prereqJson, new TypeReference<>() {});
                        prereqGraph.put(id, prereqs);
                    }
                }
                assertThat(kpCourseMap).hasSize(36);

                for (Map.Entry<Long, List<Long>> entry : prereqGraph.entrySet()) {
                    long kpId = entry.getKey();
                    long courseId = kpCourseMap.get(kpId);
                    for (Long preId : entry.getValue()) {
                        assertThat(kpCourseMap.get(preId))
                                .as("Prerequisite %s of KP %s must belong to same course %s", preId, kpId, courseId)
                                .isEqualTo(courseId);
                    }
                }
                assertAcyclicDag(prereqGraph);

                // 4. 36 个学习章节正文 (>=3 块且 >400 字符)
                int sectionCount = 0;
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT s.content_json, s.objectives_json, s.resources_json " +
                                "FROM course_study_section s JOIN course c ON c.id = s.course_id WHERE c.enabled = TRUE")) {
                    while (rs.next()) {
                        sectionCount++;
                        String content = rs.getString("content_json");
                        List<Map<String, Object>> blocks = objectMapper.readValue(content, new TypeReference<>() {});
                        assertThat(blocks.size()).isGreaterThanOrEqualTo(3);
                        assertThat(content.length()).isGreaterThan(400);
                        assertThat(rs.getString("objectives_json")).isNotBlank();
                        assertThat(rs.getString("resources_json")).isNotBlank();
                    }
                }
                assertThat(sectionCount).isEqualTo(36);

                // 5. 全部新题通过 QuestionPayloadValidator，且选项诊断 & 看板配置完整
                int questionCount = 0;
                try (ResultSet rs = stmt.executeQuery(
                        "SELECT q.course_id, q.knowledge_point_id, q.question_type, q.stem, q.options_json, q.answer_json, q.explanation, q.difficulty " +
                                "FROM quiz_question q JOIN course c ON c.id = q.course_id WHERE c.enabled = TRUE AND q.source = 'MULTI_SUBJECT_SEED'")) {
                    while (rs.next()) {
                        questionCount++;
                        List<AdminPayloads.Option> options = objectMapper.readValue(
                                rs.getString("options_json"), new TypeReference<>() {});
                        List<String> answer = objectMapper.readValue(
                                rs.getString("answer_json"), new TypeReference<>() {});
                        QuestionPayloadValidator.validate(new AdminPayloads.QuestionRequest(
                                rs.getLong("course_id"),
                                rs.getLong("knowledge_point_id"),
                                rs.getString("question_type"),
                                rs.getString("stem"),
                                options,
                                answer,
                                rs.getString("explanation"),
                                rs.getInt("difficulty")
                        ));
                    }
                }
                assertThat(questionCount).isEqualTo(43);

                try (ResultSet rs = stmt.executeQuery(
                        "SELECT COUNT(*) FROM quiz_option_diagnosis d " +
                                "JOIN quiz_question q ON q.id = d.question_id " +
                                "JOIN course c ON c.id = q.course_id " +
                                "WHERE c.enabled = TRUE AND q.source = 'MULTI_SUBJECT_SEED'")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(43);
                }

                try (ResultSet rs = stmt.executeQuery(
                        "SELECT COUNT(*) FROM teaching_dashboard_config cfg " +
                                "JOIN course c ON c.id = cfg.course_id WHERE c.enabled = TRUE AND cfg.enabled = TRUE")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(9);
                }
            }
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
    void courseRequestBeanValidationAllowsGraphSpace3AndRejectsOutOfRange() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            assertThat(validator.validate(new AdminPayloads.CourseRequest("TEST-3", "测试课程", "2026 秋季", "desc", 3))).isEmpty();
            assertThat(validator.validate(new AdminPayloads.CourseRequest("TEST-1", "测试课程", "2026 秋季", "desc", 1))).isEmpty();
            assertThat(validator.validate(new AdminPayloads.CourseRequest("TEST-4", "测试课程", "2026 秋季", "desc", 4))).isNotEmpty();
            assertThat(validator.validate(new AdminPayloads.CourseRequest("TEST-0", "测试课程", "2026 秋季", "desc", 0))).isNotEmpty();
        }
    }

    private void assertAcyclicDag(Map<Long, List<Long>> graph) {
        Map<Long, Integer> state = new HashMap<>(); // 0=unvisited, 1=visiting, 2=done
        for (Long node : graph.keySet()) {
            dfsCheck(node, graph, state);
        }
    }

    private void dfsCheck(Long node, Map<Long, List<Long>> graph, Map<Long, Integer> state) {
        int s = state.getOrDefault(node, 0);
        if (s == 2) {
            return;
        }
        assertThat(s).as("Prerequisite graph must not contain cycles at node %s", node).isEqualTo(0);
        state.put(node, 1);
        for (Long pre : graph.getOrDefault(node, List.of())) {
            dfsCheck(pre, graph, state);
        }
        state.put(node, 2);
    }
}
