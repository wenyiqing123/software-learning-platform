package edu.wfust.learning.platform.report;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.mapper.LearningReportMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 在 H2 MySQL 兼容模式下验证 R3-NF-3 学习档案 / 考前复习讲义全量 SQL 兼容性、多条错题分析去重（ONLY_FULL_GROUP_BY）及跨用户严格隔离。
 */
@SpringJUnitConfig(LearningReportPortfolioIntegrationTest.Config.class)
class LearningReportPortfolioIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    @MapperScan(basePackageClasses = LearningReportMapper.class, annotationClass = org.apache.ibatis.annotations.Mapper.class)
    static class Config {
        @Bean
        DataSource dataSource() {
            var ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:report_portfolio_it;MODE=MySQL;DB_CLOSE_DELAY=-1");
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
    }

    @Autowired
    DataSource dataSource;
    @Autowired
    LearningReportMapper mapper;

    @BeforeEach
    void initSchema() {
        String baseSql = """
                DROP ALL OBJECTS;
                CREATE TABLE sys_user (
                    id BIGINT PRIMARY KEY,
                    username VARCHAR(60),
                    display_name VARCHAR(80),
                    role VARCHAR(20) NOT NULL DEFAULT 'STUDENT'
                );
                CREATE TABLE course (
                    id BIGINT PRIMARY KEY,
                    code VARCHAR(40),
                    name VARCHAR(120),
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE course_chapter (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT,
                    name VARCHAR(120),
                    sort_order INT NOT NULL DEFAULT 1
                );
                CREATE TABLE knowledge_point (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    chapter_id BIGINT,
                    name VARCHAR(160) NOT NULL,
                    graph_entity VARCHAR(200),
                    sort_order INT NOT NULL DEFAULT 1,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE course_study_section (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    chapter_id BIGINT NOT NULL,
                    knowledge_point_id BIGINT,
                    title VARCHAR(160) NOT NULL
                );
                CREATE TABLE quiz_question (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    knowledge_point_id BIGINT,
                    question_type VARCHAR(20) NOT NULL,
                    stem TEXT NOT NULL,
                    answer_json JSON NOT NULL,
                    explanation TEXT NOT NULL,
                    difficulty TINYINT DEFAULT 2,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE wrong_question (
                    id BIGINT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    question_id BIGINT NOT NULL,
                    wrong_count INT NOT NULL DEFAULT 1,
                    status VARCHAR(20) NOT NULL DEFAULT 'UNMASTERED',
                    last_wrong_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    mastered_at TIMESTAMP(6) NULL
                );
                """;
        var populator = new ResourceDatabasePopulator(
                new ByteArrayResource(baseSql.getBytes(StandardCharsets.UTF_8)),
                new ClassPathResource("db/migration/V10__learning_notes_and_bookmarks.sql"),
                new ClassPathResource("db/migration/V20__cognitive_diagnosis_closed_loop.sql"),
                new ClassPathResource("db/migration/V21__wrong_question_closed_loop.sql")
        );
        populator.execute(dataSource);

        String seedSql = """
                INSERT INTO sys_user VALUES (1, 'stu01', '李同学', 'STUDENT'), (2, 'stu02', '王同学', 'STUDENT');
                INSERT INTO course VALUES (1, 'SE-2026', '软件工程', TRUE), (2, 'OLD', '停用课程', FALSE);
                INSERT INTO course_chapter VALUES (10, 1, '需求工程', 1), (20, 2, '旧章节', 1);
                INSERT INTO knowledge_point VALUES (100, 1, 10, '需求分析', '需求分析', 1, TRUE), (200, 2, 20, '停用知识点', '停用实体', 1, FALSE);
                INSERT INTO course_study_section VALUES (400, 1, 10, 100, '需求规约编写'), (401, 2, 20, 200, '停用小节');
                INSERT INTO quiz_question VALUES
                    (500, 1, 100, 'SINGLE', '数据流图加工命名规范？', '["A"]', '动宾短语', 2, TRUE),
                    (501, 2, 200, 'SINGLE', '停用题目？', '["B"]', '停用解析', 2, FALSE);
                INSERT INTO wrong_question (id, user_id, question_id, wrong_count, status, last_wrong_at) VALUES
                    (1, 1, 500, 3, 'UNMASTERED', '2026-11-18 10:00:00'),
                    (2, 1, 501, 2, 'UNMASTERED', '2026-11-18 11:00:00'),
                    (3, 2, 500, 5, 'UNMASTERED', '2026-11-18 12:00:00');
                INSERT INTO wrong_question_analysis (user_id, question_id, last_wrong_option, error_type, root_cause, concept_contrast, related_triples_json, remediation_steps_json) VALUES
                    (1, 500, 'B', '审题疏漏', '旧分析原因', '旧对比', '[]', '[]'),
                    (1, 500, 'C', '概念混淆', '最新归因原因', '加工用动宾短语', '[{"subject":"加工","predicate":"命名","object":"动宾短语"}]', '[]'),
                    (2, 500, 'D', '他人错因', '他人隐私分析', '他人对比', '[]', '[]');
                INSERT INTO cognitive_diagnosis_cycle (user_id, course_id, profile_type, status, initial_state_json, recommended_path_json, guidance_json, average_gain, resolved_weak_count) VALUES
                    (1, 1, 'FOUNDATION_WEAK', 'ACTIVE', '[]', '[]', '{"overview":"学生1诊断摘要","evidenceHighlights":["证据1"]}', 12.00, 1),
                    (2, 1, 'STEADY_MASTERED', 'COMPLETED', '[]', '[]', '{"overview":"学生2隐私摘要"}', 99.00, 3);
                INSERT INTO feynman_diagnosis_record (user_id, knowledge_point_id, covered_count, missing_count, misconception_count, comprehension_score) VALUES
                    (1, 100, 3, 2, 1, 72.50),
                    (2, 100, 5, 0, 0, 95.00);
                INSERT INTO learning_note (user_id, section_id, knowledge_point_id, title, content, tags_json) VALUES
                    (1, 400, NULL, '学生1小节笔记', '小节要点', '["重点"]'),
                    (1, NULL, 100, '学生1知识点笔记', '知识点要点', '["考点"]'),
                    (1, 401, NULL, '停用课程笔记', '不应返回', '[]'),
                    (2, NULL, 100, '学生2隐私笔记', '不应泄露', '[]');
                INSERT INTO learning_section_bookmark (user_id, section_id) VALUES (1, 400), (1, 401), (2, 400);
                INSERT INTO learning_point_bookmark (user_id, knowledge_point_id) VALUES (1, 100), (1, 200), (2, 100);
                """;
        new ResourceDatabasePopulator(new ByteArrayResource(seedSql.getBytes(StandardCharsets.UTF_8))).execute(dataSource);
    }

    @Test
    void isolatesQueriesByStudentFiltersDisabledAssetsAndSelectsLatestWrongAnalysis() {
        var cycle = mapper.latestDiagnosisCycle(1L, 1L);
        assertThat(cycle).isNotNull();
        assertThat(cycle.profileType()).isEqualTo("FOUNDATION_WEAK");
        assertThat(cycle.guidanceJson()).contains("学生1诊断摘要").doesNotContain("学生2");

        var wrongs = mapper.wrongPortfolioItems(1L, null);
        assertThat(wrongs).hasSize(1);
        assertThat(wrongs.getFirst().questionId()).isEqualTo(500L);
        assertThat(wrongs.getFirst().errorType()).isEqualTo("概念混淆");
        assertThat(wrongs.getFirst().rootCause()).isEqualTo("最新归因原因");

        var feynman = mapper.feynmanPortfolioRecords(1L, 1L);
        assertThat(feynman).hasSize(1);
        assertThat(feynman.getFirst().comprehensionScore()).isEqualTo(72.5);

        var notes = mapper.notePortfolioItems(1L, 1L);
        assertThat(notes).extracting(LearningReportMapper.NotePortfolioRow::title)
                .containsExactlyInAnyOrder("学生1小节笔记", "学生1知识点笔记");

        var sectionBookmarks = mapper.sectionBookmarkPortfolio(1L, null);
        assertThat(sectionBookmarks).hasSize(1);
        assertThat(sectionBookmarks.getFirst().targetId()).isEqualTo(400L);

        var pointBookmarks = mapper.pointBookmarkPortfolio(1L, 1L);
        assertThat(pointBookmarks).hasSize(1);
        assertThat(pointBookmarks.getFirst().targetId()).isEqualTo(100L);
    }
}
