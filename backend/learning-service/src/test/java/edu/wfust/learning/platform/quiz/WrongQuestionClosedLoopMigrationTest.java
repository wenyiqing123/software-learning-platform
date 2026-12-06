package edu.wfust.learning.platform.quiz;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.mapper.LearningReportMapper;
import edu.wfust.learning.platform.mapper.StudyPlanMapper;
import edu.wfust.learning.platform.mapper.TeachingDashboardMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionAnalysisMapper;
import edu.wfust.learning.platform.notes.LearningNotesMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 在真实 H2 MySQL 兼容库与 MyBatis-Plus 环境下校验 V21/V22 迁移脚本、索引及核心闭环 SQL 兼容性。
 */
@SpringJUnitConfig(WrongQuestionClosedLoopMigrationTest.Config.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WrongQuestionClosedLoopMigrationTest {

    @Configuration(proxyBeanMethods = false)
    @MapperScan(basePackages = {"edu.wfust.learning.platform.mapper", "edu.wfust.learning.platform.notes"}, annotationClass = org.apache.ibatis.annotations.Mapper.class)
    static class Config {
        @Bean
        DataSource dataSource() {
            var ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:wq_v22_it;MODE=MySQL;DB_CLOSE_DELAY=-1");
            return ds;
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource ds) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            var config = new com.baomidou.mybatisplus.core.MybatisConfiguration();
            config.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(config);
            return factory.getObject();
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource ds) {
            return new JdbcTemplate(ds);
        }
    }

    @Autowired
    DataSource dataSource;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    TeachingDashboardMapper dashboardMapper;
    @Autowired
    LearningReportMapper reportMapper;
    @Autowired
    LearningNotesMapper notesMapper;
    @Autowired
    StudyPlanMapper studyPlanMapper;
    @Autowired
    WrongQuestionAnalysisMapper analysisMapper;

    @BeforeAll
    void migrateAndSeed() {
        String baseSql = """
                DROP ALL OBJECTS;
                CREATE TABLE sys_user (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    username VARCHAR(60),
                    password_hash VARCHAR(120),
                    display_name VARCHAR(80),
                    role VARCHAR(20) NOT NULL DEFAULT 'STUDENT'
                );
                CREATE TABLE course (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    code VARCHAR(40),
                    name VARCHAR(120),
                    term VARCHAR(40),
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE knowledge_point (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    name VARCHAR(160) NOT NULL,
                    graph_entity VARCHAR(200),
                    sort_order INT NOT NULL DEFAULT 0,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE quiz_question (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    knowledge_point_id BIGINT,
                    question_type VARCHAR(24),
                    stem TEXT NOT NULL,
                    options_json TEXT,
                    answer_json TEXT,
                    explanation TEXT,
                    difficulty TINYINT DEFAULT 2,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE wrong_question (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    question_id BIGINT NOT NULL,
                    wrong_count INT NOT NULL DEFAULT 1,
                    status VARCHAR(24) NOT NULL DEFAULT 'UNMASTERED',
                    last_wrong_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    mastered_at TIMESTAMP(6) NULL
                );
                CREATE TABLE learning_note (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    section_id BIGINT NULL,
                    knowledge_point_id BIGINT NULL,
                    title VARCHAR(160) NOT NULL,
                    content TEXT NOT NULL,
                    tags_json TEXT NOT NULL,
                    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                );
                CREATE TABLE daily_study_plan (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    plan_date DATE NOT NULL,
                    budget_minutes INT NOT NULL DEFAULT 30,
                    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    UNIQUE KEY uk_dsp_user_date (user_id, plan_date)
                );
                CREATE TABLE daily_study_task (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    plan_id BIGINT NOT NULL,
                    user_id BIGINT NOT NULL,
                    task_type VARCHAR(24) NOT NULL,
                    target_id BIGINT NOT NULL,
                    target_title VARCHAR(200) NOT NULL,
                    target_detail VARCHAR(200) NOT NULL,
                    minutes INT NOT NULL DEFAULT 10,
                    reason VARCHAR(200) NOT NULL,
                    state VARCHAR(24) NOT NULL DEFAULT 'PENDING',
                    sort_order INT NOT NULL DEFAULT 0,
                    course_id BIGINT NULL,
                    completed_at TIMESTAMP(6) NULL
                );
                """;
        var populator = new ResourceDatabasePopulator(
                new ByteArrayResource(baseSql.getBytes(StandardCharsets.UTF_8)),
                new ClassPathResource("db/migration/V21__wrong_question_closed_loop.sql"),
                new ClassPathResource("db/migration/V22__wrong_question_indexes.sql")
        );
        populator.execute(dataSource);

        // 准备学生与管理员及基础题目数据
        jdbc.update("INSERT INTO sys_user(id, username, password_hash, display_name, role) VALUES (9001, 'stu9001', 'h', '学生甲', 'STUDENT')");
        jdbc.update("INSERT INTO sys_user(id, username, password_hash, display_name, role) VALUES (9002, 'adm9002', 'h', '教师乙', 'ADMIN')");
        jdbc.update("INSERT INTO course(id, code, name, term, enabled) VALUES (901, 'SE901', '测试软件工程', '2026春', TRUE)");
        jdbc.update("INSERT INTO knowledge_point(id, course_id, name, graph_entity, sort_order, enabled) VALUES (9010, 901, 'UML 用例图', 'UML用例图', 1, TRUE)");
        jdbc.update("INSERT INTO quiz_question(id, course_id, knowledge_point_id, question_type, stem, options_json, answer_json, explanation, difficulty, enabled) VALUES (90100, 901, 9010, 'SINGLE', '用例图测试题', '[]', '[\"A\"]', '标准解析', 2, TRUE)");
        jdbc.update("INSERT INTO wrong_question(id, user_id, question_id, wrong_count, status) VALUES (9500, 9001, 90100, 3, 'UNMASTERED')");

        // 写入学生早/晚两条分析记录和管理员一条更新的分析记录，验证 commonMistakes 确定性取学生最新行
        jdbc.update("INSERT INTO wrong_question_analysis(user_id, question_id, last_wrong_option, error_type, root_cause, concept_contrast, related_triples_json, remediation_steps_json, source, created_at, updated_at) VALUES (9001, 90100, 'C', '条件遗漏', '旧根因', '对比', '[]', '[]', 'RULE_FALLBACK', '2026-12-06 08:00:00', '2026-12-06 08:00:00')");
        jdbc.update("INSERT INTO wrong_question_analysis(user_id, question_id, last_wrong_option, error_type, root_cause, concept_contrast, related_triples_json, remediation_steps_json, source, created_at, updated_at) VALUES (9001, 90100, 'B', '概念混淆', '学生最新根因', '对比', '[{\"subject\":\"UML用例图\",\"predicate\":\"描述\",\"object\":\"功能边界\",\"interpretation\":\"解读\"}]', '[]', 'LLM', '2026-12-06 09:00:00', '2026-12-06 09:00:00')");
        jdbc.update("INSERT INTO wrong_question_analysis(user_id, question_id, last_wrong_option, error_type, root_cause, concept_contrast, related_triples_json, remediation_steps_json, source, created_at, updated_at) VALUES (9002, 90100, 'D', '管理员干扰项', '不应该返回管理员分析', '对比', '[]', '[]', 'LLM', '2026-12-06 10:00:00', '2026-12-06 10:00:00')");
    }

    @Test
    void v21AndV22IndexesExist() {
        List<String> indexNames = jdbc.queryForList(
                "SELECT LOWER(INDEX_NAME) FROM INFORMATION_SCHEMA.INDEXES WHERE LOWER(TABLE_NAME) IN ('wrong_question_analysis', 'wrong_question_remediation_log')",
                String.class
        );
        assertThat(indexNames).anyMatch(name -> name.contains("uk_wq_analysis_user_q_opt"));
        assertThat(indexNames).anyMatch(name -> name.contains("idx_wq_analysis_q_updated"));
        assertThat(indexNames).anyMatch(name -> name.contains("idx_wq_rem_user_created"));
    }

    @Test
    void commonMistakesReturnsDeterministicStudentAnalysisAndExcludesAdmin() {
        var rows = dashboardMapper.commonMistakes(901L);
        assertThat(rows).hasSize(1);
        var row = rows.getFirst();
        assertThat(row.questionId()).isEqualTo(90100L);
        assertThat(row.topWrongOption()).isEqualTo("B");
        assertThat(row.commonErrorType()).isEqualTo("概念混淆");
        assertThat(row.commonRootCause()).isEqualTo("学生最新根因");
    }

    @Test
    void reportMapperAggregatesWrongRemediationAndErrorDistribution() {
        var now = LocalDateTime.of(2026, 12, 7, 0, 0);
        var summary = reportMapper.wrongRemediation(9001L, 901L, now.minusDays(7), now.plusDays(1));
        assertThat(summary.unmasteredCount()).isEqualTo(1L);
        assertThat(summary.masteredTotal()).isEqualTo(0L);

        var dist = reportMapper.errorTypeDistribution(9001L, 901L);
        assertThat(dist).isNotEmpty();

        var recent = analysisMapper.findRecentUnmasteredErrorTypes(9001L, 901L);
        assertThat(recent).hasSize(2);
    }

    @Test
    void notesFindByMarkerAndStudyPlanTaskSyncWorkOnMigratedSchema() {
        var note = new LearningNotesMapper.NoteRow();
        note.setUserId(9001L);
        note.setKnowledgePointId(9010L);
        note.setTitle("错题复盘 [错题归因#90100]");
        note.setContent("复盘内容");
        note.setTagsJson("[\"错题归因\"]");
        notesMapper.insert(note);

        var found = notesMapper.findByUserAndMarker(9001L, "[错题归因#90100]");
        assertThat(found).isNotNull();
        assertThat(found.getId()).isEqualTo(note.getId());

        var planDate = LocalDate.of(2026, 12, 7);
        studyPlanMapper.savePlan(new StudyPlanMapper.PlanRow(null, 9001L, planDate, 30));
        var plan = studyPlanMapper.findPlan(9001L, planDate);
        studyPlanMapper.insertTask(new StudyPlanMapper.TaskRow(
                null, plan.id(), 9001L, "REVIEW", 9500L, "错题复习", "UML 用例图", 8, "巩固", "PENDING", 1, 901L));

        int updated = studyPlanMapper.completePendingTaskByTypeAndTarget(
                9001L, plan.id(), "REVIEW", 9500L, LocalDateTime.of(2026, 12, 7, 10, 0));
        assertThat(updated).isEqualTo(1);
        assertThat(studyPlanMapper.tasks(9001L, plan.id()).getFirst().state()).isEqualTo("COMPLETED");
    }
}
