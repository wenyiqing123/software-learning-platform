package edu.wfust.learning.platform.seed;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.admin.AdminPayloads;
import edu.wfust.learning.platform.admin.KnowledgeCoverageAuditService;
import edu.wfust.learning.platform.admin.QuestionPayloadValidator;
import edu.wfust.learning.platform.course.content.CourseStudyMapper;
import edu.wfust.learning.platform.knowledge.PythonGraphClient;
import edu.wfust.learning.platform.mapper.AdminContentAuditMapper;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.MicroLessonMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.microcourse.AiMicroLessonClient;
import edu.wfust.learning.platform.microcourse.MicroLessonService;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 验证 Space 3 九门课程 36 节已发布证据微课与 65 道同源梯度变式题的启动期幂等补齐、
 * 真实图谱三元组溯源、无管理员空库外键安全以及教师手工发布版本保护。
 */
class Space3TeachingAssetBootstrapTest {

    private final ObjectMapper json = JsonMapper.builder().build();
    private final Clock fixedClock = Clock.fixed(Instant.parse("2026-12-26T08:00:00Z"), ZoneId.of("Asia/Shanghai"));

    @Test
    void seedsGradientVariantsAndPublishedMicroLessonsIdempotentlyWithRealSpace3Triples() throws Exception {
        String dbName = "space3_asset_seed_" + UUID.randomUUID().toString().replace("-", "");
        SingleConnectionDataSource ds = new SingleConnectionDataSource(
                "jdbc:h2:mem:" + dbName + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                "",
                true
        );
        try {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            createV24CompatibleTables(jdbc);

            // 应用真实 V24 多学科迁移脚本（初始无 sys_user 管理员账号）
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V24__multi_subject_space3_switch.sql"))
                    .execute(ds);

            TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            Space3TeachingAssetBootstrap bootstrap = new Space3TeachingAssetBootstrap(jdbc, tx, json, fixedClock, null, true);

            // 阶段 1：空库无 ADMIN 账号时，仅安全落库 65 道梯度同源变式题与错因诊断，不造幽灵用户、不抛外键异常
            Space3TeachingAssetBootstrap.SeedReport phase1 = bootstrap.seedIfNeeded();
            assertThat(phase1.insertedQuestions()).isEqualTo(65);
            assertThat(phase1.insertedDiagnoses()).isGreaterThanOrEqualTo(65);
            assertThat(phase1.insertedMicroLessons()).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user", Integer.class)).isZero();

            // V24 原有 MULTI_SUBJECT_SEED 保持 43 道不变；每个知识点启用题目数均 >= 3（总计 108 题）
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM quiz_question q JOIN course c ON c.id = q.course_id " +
                            "WHERE c.enabled = TRUE AND q.source = 'MULTI_SUBJECT_SEED'",
                    Integer.class)).isEqualTo(43);
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM quiz_question q JOIN course c ON c.id = q.course_id " +
                            "WHERE c.enabled = TRUE AND q.enabled = TRUE",
                    Integer.class)).isEqualTo(108);

            List<Integer> perPointCounts = jdbc.queryForList(
                    "SELECT COUNT(q.id) FROM knowledge_point kp " +
                            "JOIN course c ON c.id = kp.course_id " +
                            "LEFT JOIN quiz_question q ON q.knowledge_point_id = kp.id AND q.enabled = TRUE " +
                            "WHERE c.enabled = TRUE AND kp.enabled = TRUE GROUP BY kp.id",
                    Integer.class);
            assertThat(perPointCounts).hasSize(36).allMatch(cnt -> cnt >= 3);

            // 校验全部 108 道题目均通过 QuestionPayloadValidator 领域不变量校验且不含禁用词
            List<Map<String, Object>> allQuestions = jdbc.queryForList(
                    "SELECT course_id, knowledge_point_id, question_type, stem, options_json, answer_json, explanation, difficulty " +
                            "FROM quiz_question WHERE enabled = TRUE");
            for (Map<String, Object> row : allQuestions) {
                List<AdminPayloads.Option> options = json.readValue(
                        String.valueOf(row.get("options_json")), new TypeReference<>() {});
                List<String> answer = json.readValue(
                        String.valueOf(row.get("answer_json")), new TypeReference<>() {});
                String stem = String.valueOf(row.get("stem"));
                String explanation = String.valueOf(row.get("explanation"));
                QuestionPayloadValidator.validate(new AdminPayloads.QuestionRequest(
                        ((Number) row.get("course_id")).longValue(),
                        ((Number) row.get("knowledge_point_id")).longValue(),
                        String.valueOf(row.get("question_type")),
                        stem,
                        options,
                        answer,
                        explanation,
                        ((Number) row.get("difficulty")).intValue()
                ));
                assertThat(stem + " " + explanation).doesNotContainIgnoringCase("SM-2");
            }

            // 阶段 2：管理员引导创建后再次执行，自动幂等补齐 36 篇已发布证据微课，且题目零重复插入
            jdbc.update("INSERT INTO sys_user (id, username, password_hash, display_name, role, enabled) " +
                    "VALUES (5, 'admin', '$2a$10$seedhash', '课程管理员', 'ADMIN', TRUE)");

            Space3TeachingAssetBootstrap.SeedReport phase2 = bootstrap.seedIfNeeded();
            assertThat(phase2.insertedQuestions()).isZero();
            assertThat(phase2.insertedDiagnoses()).isZero();
            assertThat(phase2.insertedMicroLessons()).isEqualTo(36);

            // 接入真实 MyBatis Mapper、覆盖体检服务与微课发布查询服务核验四维 100% 覆盖
            SqlSessionFactory sessionFactory = buildSqlSessionFactory(ds);
            SqlSessionTemplate session = new SqlSessionTemplate(sessionFactory);
            CourseMapper courseMapper = session.getMapper(CourseMapper.class);
            CourseStudyMapper studyMapper = session.getMapper(CourseStudyMapper.class);
            KnowledgePointMapper pointMapper = session.getMapper(KnowledgePointMapper.class);
            QuizQuestionMapper questionMapper = session.getMapper(QuizQuestionMapper.class);
            MicroLessonMapper microLessonMapper = session.getMapper(MicroLessonMapper.class);
            AdminContentAuditMapper auditMapper = session.getMapper(AdminContentAuditMapper.class);

            KnowledgeCoverageAuditService coverageService = new KnowledgeCoverageAuditService(courseMapper, auditMapper);
            KnowledgeCoverageAuditService.CoverageAuditReport report = coverageService.audit(null);
            assertThat(report.summary().totalPoints()).isEqualTo(36);
            assertThat(report.summary().fullyCoveredPoints()).isEqualTo(36);
            assertThat(report.summary().missingQuestionsCount()).isZero();
            assertThat(report.summary().missingDiagnosisCount()).isZero();
            assertThat(report.summary().missingMicroLessonCount()).isZero();
            assertThat(report.summary().missingFlashcardCount()).isZero();
            assertThat(report.summary().publishedMicroLessonsTotal()).isEqualTo(36);
            assertThat(report.summary().coveredQuestionsTotal()).isEqualTo(108);

            // 加载真实 Space 3 三元组 CSV，逐篇断言 36 节已发布微课三元组 100% 真实存在、自测题 ID 真实可查
            Set<String> realSpace3Triples = loadRealSpace3Triples();
            assertThat(realSpace3Triples).isNotEmpty();

            MicroLessonService microLessonService = new MicroLessonService(
                    courseMapper, studyMapper, pointMapper, questionMapper, microLessonMapper,
                    mock(PythonGraphClient.class), mock(AiMicroLessonClient.class), json, fixedClock);

            List<Map<String, Object>> sections = jdbc.queryForList(
                    "SELECT s.id AS section_id, s.course_id, s.knowledge_point_id " +
                            "FROM course_study_section s JOIN course c ON c.id = s.course_id WHERE c.enabled = TRUE");
            assertThat(sections).hasSize(36);

            for (Map<String, Object> sec : sections) {
                long courseId = ((Number) sec.get("course_id")).longValue();
                long sectionId = ((Number) sec.get("section_id")).longValue();
                long kpId = ((Number) sec.get("knowledge_point_id")).longValue();

                MicroLessonService.DraftView lesson = microLessonService.published(courseId, sectionId);
                assertThat(lesson.status()).isEqualTo("PUBLISHED");
                assertThat(lesson.title()).isNotBlank();
                assertThat(lesson.generatedText()).hasSizeGreaterThan(220).doesNotContainIgnoringCase("SM-2");
                assertThat(lesson.objectives()).isNotEmpty();
                assertThat(lesson.triples()).hasSizeGreaterThanOrEqualTo(2);
                assertThat(lesson.evidence()).isNotNull();
                assertThat(lesson.evidence().knowledgePointId()).isEqualTo(kpId);
                assertThat(lesson.evidence().tripleCount()).isEqualTo(lesson.triples().size());

                for (MicroLessonService.TripleView triple : lesson.triples()) {
                    String key = triple.subject() + "\t" + triple.predicate() + "\t" + triple.object();
                    assertThat(realSpace3Triples)
                            .as("Micro-lesson triple must exist verbatim in Space 3 CSV: %s", key)
                            .contains(key);
                }

                assertThat(lesson.selfTests()).hasSize(3);
                for (MicroLessonService.SelfTestView st : lesson.selfTests()) {
                    Integer matched = jdbc.queryForObject(
                            "SELECT COUNT(*) FROM quiz_question WHERE id = ? AND knowledge_point_id = ? AND enabled = TRUE",
                            Integer.class, st.questionId(), kpId);
                    assertThat(matched).isEqualTo(1);
                }
                assertThat(lesson.commonErrors()).isNotEmpty()
                        .allMatch(err -> err.wrongCount() == 0L && !err.stem().isBlank() && !err.explanation().isBlank());
            }

            // 阶段 3：重复执行严格幂等，且教师人工修订发布的新版微课绝不被覆盖
            Space3TeachingAssetBootstrap.SeedReport phase3 = bootstrap.seedIfNeeded();
            assertThat(phase3.insertedQuestions()).isZero();
            assertThat(phase3.insertedDiagnoses()).isZero();
            assertThat(phase3.insertedMicroLessons()).isZero();

            long firstCourseId = ((Number) sections.getFirst().get("course_id")).longValue();
            long firstSectionId = ((Number) sections.getFirst().get("section_id")).longValue();
            jdbc.update("UPDATE micro_lesson_draft SET title = '教师人工审定精修版微课' " +
                    "WHERE course_id = ? AND section_id = ? AND status = 'PUBLISHED'", firstCourseId, firstSectionId);

            Space3TeachingAssetBootstrap freshBootstrap = new Space3TeachingAssetBootstrap(jdbc, tx, json, fixedClock, null, true);
            assertThat(freshBootstrap.seedIfNeeded().insertedMicroLessons()).isZero();
            assertThat(microLessonService.published(firstCourseId, firstSectionId).title())
                    .isEqualTo("教师人工审定精修版微课");

            // 阶段 4：全部 108 道题目在同知识点下均至少拥有 2 道其余启用同源变式题，满足错题闭环 TARGET_VERIFY_COUNT = 2
            List<Integer> siblingVariantCounts = jdbc.queryForList(
                    "SELECT (SELECT COUNT(*) FROM quiz_question q2 " +
                            "        WHERE q2.course_id = q1.course_id " +
                            "          AND q2.knowledge_point_id = q1.knowledge_point_id " +
                            "          AND q2.enabled = TRUE " +
                            "          AND q2.id <> q1.id) AS sibling_cnt " +
                            "FROM quiz_question q1 JOIN course c ON c.id = q1.course_id " +
                            "WHERE c.enabled = TRUE AND q1.enabled = TRUE",
                    Integer.class
            );
            assertThat(siblingVariantCounts)
                    .hasSize(108)
                    .allMatch(cnt -> cnt >= edu.wfust.learning.platform.quiz.WrongQuestionClosedLoopService.TARGET_VERIFY_COUNT);
        } finally {
            ds.destroy();
        }
    }

    private static SqlSessionFactory buildSqlSessionFactory(SingleConnectionDataSource ds) throws Exception {
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        MybatisConfiguration cfg = new MybatisConfiguration();
        cfg.setMapUnderscoreToCamelCase(true);
        cfg.addMapper(CourseMapper.class);
        cfg.addMapper(CourseStudyMapper.class);
        cfg.addMapper(KnowledgePointMapper.class);
        cfg.addMapper(QuizQuestionMapper.class);
        cfg.addMapper(MicroLessonMapper.class);
        cfg.addMapper(AdminContentAuditMapper.class);
        factory.setConfiguration(cfg);
        return factory.getObject();
    }

    private static Set<String> loadRealSpace3Triples() throws Exception {
        Path csvPath = Files.exists(Path.of("../../python-knowledge-bridge/nebula/space3_triples.csv"))
                ? Path.of("../../python-knowledge-bridge/nebula/space3_triples.csv")
                : Path.of("python-knowledge-bridge/nebula/space3_triples.csv");
        assertThat(Files.isRegularFile(csvPath)).as("space3_triples.csv must exist at %s", csvPath).isTrue();
        Set<String> triples = new HashSet<>();
        try (BufferedReader reader = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) {
            String header = reader.readLine();
            assertThat(header).isEqualTo("subject,predicate,object");
            String line;
            while ((line = reader.readLine()) != null) {
                List<String> cols = parseCsvTriplet(line);
                if (cols.size() == 3) {
                    triples.add(cols.get(0).trim() + "\t" + cols.get(1).trim() + "\t" + cols.get(2).trim());
                }
            }
        }
        return triples;
    }

    private static List<String> parseCsvTriplet(String line) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>(3);
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        out.add(cur.toString());
        return out;
    }

    private static void createV24CompatibleTables(JdbcTemplate jdbc) {
        jdbc.execute("""
            CREATE TABLE sys_user (
              id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
              username VARCHAR(60) NOT NULL UNIQUE,
              password_hash VARCHAR(100) NOT NULL,
              display_name VARCHAR(80) NOT NULL,
              role VARCHAR(20) NOT NULL DEFAULT 'STUDENT',
              enabled BOOLEAN NOT NULL DEFAULT TRUE,
              created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
              updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )""");
        jdbc.execute("""
            CREATE TABLE course (
              id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
              code VARCHAR(40) NOT NULL,
              name VARCHAR(120) NOT NULL,
              term VARCHAR(40) NOT NULL,
              description VARCHAR(500),
              graph_space_id INT NOT NULL DEFAULT 1,
              enabled BOOLEAN NOT NULL DEFAULT TRUE,
              created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )""");
        jdbc.execute("""
            CREATE TABLE teaching_dashboard_config (
              id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
              course_id BIGINT NOT NULL,
              default_days INT NOT NULL DEFAULT 7,
              enabled BOOLEAN NOT NULL DEFAULT TRUE
            )""");
        jdbc.execute("""
            CREATE TABLE course_chapter (
              id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
              course_id BIGINT NOT NULL,
              name VARCHAR(120) NOT NULL,
              description VARCHAR(500),
              sort_order INT NOT NULL DEFAULT 1
            )""");
        jdbc.execute("""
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
        jdbc.execute("""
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
        jdbc.execute("""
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
              enabled BOOLEAN NOT NULL DEFAULT TRUE,
              created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
              updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )""");
        jdbc.execute("""
            CREATE TABLE quiz_option_diagnosis (
              id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
              question_id BIGINT NOT NULL,
              option_key VARCHAR(32) NOT NULL,
              knowledge_point_id BIGINT NOT NULL,
              rationale VARCHAR(1000),
              enabled BOOLEAN NOT NULL DEFAULT TRUE,
              created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
              updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )""");
        jdbc.execute("""
            CREATE TABLE micro_lesson_draft (
              id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
              course_id BIGINT NOT NULL,
              section_id BIGINT NOT NULL,
              title VARCHAR(160) NOT NULL,
              status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
              summary CLOB NOT NULL,
              objectives_json CLOB NOT NULL,
              triples_json CLOB NOT NULL,
              common_errors_json CLOB NOT NULL,
              self_test_json CLOB NOT NULL,
              prerequisites_json CLOB NOT NULL,
              generated_text CLOB NOT NULL,
              evidence_json CLOB NOT NULL,
              created_by BIGINT NOT NULL,
              created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
              updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
              published_at TIMESTAMP NULL,
              CONSTRAINT fk_micro_lesson_creator FOREIGN KEY (created_by) REFERENCES sys_user(id) ON DELETE RESTRICT
            )""");
        jdbc.execute("""
            CREATE TABLE flashcard_review_state (
              id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
              user_id BIGINT NOT NULL,
              knowledge_point_id BIGINT NOT NULL,
              next_due_at TIMESTAMP NULL
            )""");
    }
}
