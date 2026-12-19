package edu.wfust.learning.platform.diagnosis;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper;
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
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 在真实 H2 MySQL 兼容库与 MyBatis-Plus 环境下校验 V20 表结构及 CognitiveDiagnosisMapper 全量 SQL 兼容性。
 */
@SpringJUnitConfig(CognitiveDiagnosisMapperIntegrationTest.Config.class)
class CognitiveDiagnosisMapperIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    @MapperScan(basePackageClasses = CognitiveDiagnosisMapper.class, annotationClass = org.apache.ibatis.annotations.Mapper.class)
    static class Config {
        @Bean
        DataSource dataSource() {
            var ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:cd_mapper_it;MODE=MySQL;DB_CLOSE_DELAY=-1");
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
    CognitiveDiagnosisMapper mapper;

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
                    sort_order INT DEFAULT 0
                );
                CREATE TABLE knowledge_point (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    chapter_id BIGINT,
                    name VARCHAR(160) NOT NULL,
                    graph_entity VARCHAR(200),
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE quiz_question (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    knowledge_point_id BIGINT,
                    difficulty TINYINT DEFAULT 2,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE quiz_attempt (
                    id BIGINT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    question_id BIGINT NOT NULL,
                    is_correct TINYINT(1) NOT NULL,
                    submitted_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
                );
                CREATE TABLE course_study_section (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    chapter_id BIGINT NOT NULL,
                    knowledge_point_id BIGINT NOT NULL,
                    title VARCHAR(160) NOT NULL
                );
                CREATE TABLE course_study_progress (
                    user_id BIGINT NOT NULL,
                    section_id BIGINT NOT NULL,
                    completed BOOLEAN NOT NULL DEFAULT FALSE,
                    PRIMARY KEY (user_id, section_id)
                );
                CREATE TABLE micro_lesson_draft (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    section_id BIGINT NOT NULL,
                    title VARCHAR(160) NOT NULL,
                    status VARCHAR(20) NOT NULL DEFAULT 'PUBLISHED'
                );
                CREATE TABLE flashcard_review_state (
                    id BIGINT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    knowledge_point_id BIGINT NOT NULL,
                    review_count INT NOT NULL DEFAULT 0,
                    next_due_at TIMESTAMP(6) NOT NULL
                );
                """;
        var populator = new ResourceDatabasePopulator(
                new ByteArrayResource(baseSql.getBytes(StandardCharsets.UTF_8)),
                new ClassPathResource("db/migration/V20__cognitive_diagnosis_closed_loop.sql")
        );
        populator.execute(dataSource);

        String seedSql = """
                INSERT INTO sys_user VALUES (1, 'stu1', '李同学', 'STUDENT'), (2, 'admin', '王教师', 'ADMIN');
                INSERT INTO course VALUES (1, 'SE-2026', '软件工程', TRUE);
                INSERT INTO course_chapter VALUES (10, 1, '需求工程', 1);
                INSERT INTO knowledge_point VALUES (100, 1, 10, '需求分析', '需求分析', TRUE);
                INSERT INTO quiz_question (id, course_id, knowledge_point_id, difficulty, enabled) VALUES (200, 1, 100, 4, TRUE), (201, 1, 100, 2, TRUE);
                INSERT INTO quiz_attempt (id, user_id, question_id, is_correct, submitted_at) VALUES (300, 1, 200, 0, CURRENT_TIMESTAMP(6)), (301, 1, 201, 1, CURRENT_TIMESTAMP(6));
                INSERT INTO course_study_section VALUES (400, 1, 10, 100, '从真实问题到需求');
                INSERT INTO course_study_progress VALUES (1, 400, TRUE);
                INSERT INTO micro_lesson_draft VALUES (500, 1, 400, '需求分析证据微课', 'PUBLISHED');
                INSERT INTO flashcard_review_state VALUES (600, 1, 100, 2, '2026-11-29 10:00:00');
                INSERT INTO feynman_diagnosis_record (user_id, knowledge_point_id, covered_count, missing_count, misconception_count, comprehension_score)
                VALUES (1, 100, 3, 1, 0, 75.00);
                INSERT INTO cognitive_diagnosis_cycle (user_id, course_id, profile_type, status, initial_state_json, recommended_path_json, guidance_json, average_gain, resolved_weak_count)
                VALUES (1, 1, 'FOUNDATION_WEAK', 'COMPLETED', '[]', '[]', '{}', 16.50, 1),
                       (2, 1, 'COLD_START', 'COMPLETED', '[]', '[]', '{}', 99.00, 5);
                """;
        new ResourceDatabasePopulator(new ByteArrayResource(seedSql.getBytes(StandardCharsets.UTF_8))).execute(dataSource);
    }

    @Test
    void executesAllDiagnosisQueriesAndFiltersOutAdminCyclesInAnonymousAggregates() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 12, 0);

        var attempts = mapper.difficultyAttemptsByUser(1L, 1L);
        assertThat(attempts).hasSize(2);

        var feynman = mapper.latestFeynmanByUser(1L, 1L);
        assertThat(feynman).singleElement().satisfies(row -> {
            assertThat(row.knowledgePointId()).isEqualTo(100L);
            assertThat(row.comprehensionScore()).isEqualTo(75.0);
        });

        var resources = mapper.sectionResourcesByCourse(1L, 1L);
        assertThat(resources).singleElement().satisfies(row -> {
            assertThat(row.sectionCompleted()).isTrue();
            assertThat(row.microLessonId()).isEqualTo(500L);
        });

        var userResources = mapper.sectionResourcesByUser(1L);
        assertThat(userResources).singleElement().satisfies(row -> {
            assertThat(row.knowledgePointId()).isEqualTo(100L);
            assertThat(row.sectionCompleted()).isTrue();
            assertThat(row.microLessonId()).isEqualTo(500L);
        });

        var chapters = mapper.courseChaptersByCourse(1L);
        assertThat(chapters).singleElement().satisfies(ch -> {
            assertThat(ch.chapterId()).isEqualTo(10L);
            assertThat(ch.chapterName()).isEqualTo("需求工程");
            assertThat(ch.sortOrder()).isEqualTo(1);
        });

        var flashcards = mapper.flashcardStatesByUser(1L, 1L, now);
        assertThat(flashcards).singleElement().satisfies(row -> {
            assertThat(row.reviewCount()).isEqualTo(2);
            assertThat(row.due()).isTrue();
        });

        var highErrors = mapper.highDifficultyErrorsByUser(1L, 1L);
        assertThat(highErrors).singleElement().satisfies(row -> assertThat(row.errorCount()).isEqualTo(1L));

        // 匿名管理端统计仅纳入学籍 STUDENT（id=1），自动剔除 ADMIN（id=2）
        var profiles = mapper.profileDistribution(null);
        assertThat(profiles).singleElement().satisfies(row -> {
            assertThat(row.profileType()).isEqualTo("FOUNDATION_WEAK");
            assertThat(row.learnerCount()).isEqualTo(1L);
        });

        var gain = mapper.cycleGainSummary(1L);
        assertThat(gain.completedCycles()).isEqualTo(1L);
        assertThat(gain.averageGain()).isEqualTo(16.5);
        assertThat(gain.totalResolvedWeakPoints()).isEqualTo(1L);

        var closure = mapper.studentClosureSummary(1L, null);
        assertThat(closure.completedCycles()).isEqualTo(1L);
        assertThat(closure.resolvedWeakPoints()).isEqualTo(1L);

        // 匿名 DTO 不包含任何学生身份标识字段
        for (Class<?> dto : List.of(CognitiveDiagnosisMapper.ProfileCountRow.class, CognitiveDiagnosisMapper.CycleGainRow.class)) {
            List<String> fields = Arrays.stream(dto.getRecordComponents()).map(RecordComponent::getName).toList();
            assertThat(fields).doesNotContain("userId", "user_id", "username", "studentId", "studentName");
        }
    }
}
