package edu.wfust.learning.platform.dashboard;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.mapper.TeachingDashboardMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringJUnitConfig(TeachingDashboardCommonMistakesH2Test.Config.class)
class TeachingDashboardCommonMistakesH2Test {

    @Configuration
    @MapperScan(basePackageClasses = TeachingDashboardMapper.class, annotationClass = org.apache.ibatis.annotations.Mapper.class)
    static class Config {
        @Bean
        DataSource dataSource() {
            var ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:td_mode_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
            return ds;
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource ds) {
            return new JdbcTemplate(ds);
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource ds) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            var cfg = new com.baomidou.mybatisplus.core.MybatisConfiguration();
            cfg.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(cfg);
            return factory.getObject();
        }
    }

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TeachingDashboardMapper mapper;

    @Test
    void commonMistakesAggregatesModalStudentOptionAndErrorTypeIgnoringLatestOutlierAndAdmins() {
        String baseSql = """
                DROP ALL OBJECTS;
                CREATE TABLE sys_user (id BIGINT PRIMARY KEY, username VARCHAR(60), role VARCHAR(20) NOT NULL DEFAULT 'STUDENT');
                CREATE TABLE course (id BIGINT PRIMARY KEY, code VARCHAR(40), name VARCHAR(120), enabled BOOLEAN NOT NULL DEFAULT TRUE);
                CREATE TABLE knowledge_point (id BIGINT PRIMARY KEY, course_id BIGINT NOT NULL, name VARCHAR(160) NOT NULL, enabled BOOLEAN NOT NULL DEFAULT TRUE);
                CREATE TABLE quiz_question (id BIGINT PRIMARY KEY, course_id BIGINT NOT NULL, knowledge_point_id BIGINT, stem VARCHAR(500) NOT NULL, explanation TEXT, enabled BOOLEAN NOT NULL DEFAULT TRUE);
                CREATE TABLE wrong_question (id BIGINT PRIMARY KEY, user_id BIGINT NOT NULL, question_id BIGINT NOT NULL, wrong_count INT NOT NULL DEFAULT 1, status VARCHAR(20) NOT NULL DEFAULT 'UNMASTERED');
                """;
        new ResourceDatabasePopulator(
                new ByteArrayResource(baseSql.getBytes(StandardCharsets.UTF_8)),
                new ClassPathResource("db/migration/V21__wrong_question_closed_loop.sql")
        ).execute(dataSource);

        jdbc.update("INSERT INTO sys_user VALUES (1, 'admin', 'ADMIN'), (11, 's11', 'STUDENT'), (12, 's12', 'STUDENT'), (13, 's13', 'STUDENT'), (14, 's14', 'STUDENT')");
        jdbc.update("INSERT INTO course VALUES (1, 'SE-1', '软件工程', TRUE)");
        jdbc.update("INSERT INTO knowledge_point VALUES (5, 1, '边界值分析', TRUE)");
        jdbc.update("INSERT INTO quiz_question VALUES (10, 1, 5, '边界值测试用例设计题目', '默认标准解析', TRUE)");

        // 4 名学生答错，另有管理员 1 条高频错题干扰项
        jdbc.update("INSERT INTO wrong_question VALUES (1, 11, 10, 2, 'UNMASTERED'), (2, 12, 10, 1, 'UNMASTERED'), (3, 13, 10, 1, 'UNMASTERED'), (4, 14, 10, 1, 'UNMASTERED'), (5, 1, 10, 99, 'UNMASTERED')");

        // 3 名较早作答学生选错 B / 边界条件遗漏（真实众数）；1 名最晚学生选错 A / 概念混淆（时间更新但不是众数）
        jdbc.update("""
                INSERT INTO wrong_question_analysis (user_id, question_id, last_wrong_option, error_type, root_cause, concept_contrast, related_triples_json, remediation_steps_json, source, created_at, updated_at)
                VALUES
                  (11, 10, 'B', '边界条件遗漏', '早期众数根因1', '对比', '[]', '[]', 'RULE_FALLBACK', '2026-12-01 10:00:00', '2026-12-01 10:00:00'),
                  (12, 10, 'B', '边界条件遗漏', '早期众数根因2', '对比', '[]', '[]', 'RULE_FALLBACK', '2026-12-02 10:00:00', '2026-12-02 10:00:00'),
                  (13, 10, 'B', '边界条件遗漏', '最新众数根因：未检查空边界', '对比', '[{"subject":"边界值分析","predicate":"检测","object":"上点与离点"}]', '[]', 'LLM', '2026-12-03 10:00:00', '2026-12-03 10:00:00'),
                  (14, 10, 'A', '概念混淆', '最晚单个离群根因', '对比', '[]', '[]', 'LLM', '2026-12-08 10:00:00', '2026-12-08 10:00:00'),
                  (1,  10, 'D', '管理员干扰错因', '管理员账号不应混入统计', '对比', '[]', '[]', 'LLM', '2026-12-08 12:00:00', '2026-12-08 12:00:00')
                """);

        List<TeachingDashboardMapper.CommonMistake> list = mapper.commonMistakes(1L);
        assertThat(list).hasSize(1);
        TeachingDashboardMapper.CommonMistake item = list.getFirst();
        assertThat(item.questionId()).isEqualTo(10L);
        assertThat(item.wrongLearners()).isEqualTo(4L);
        assertThat(item.totalWrongCount()).isEqualTo(5L);
        assertThat(item.topWrongOption()).isEqualTo("B");
        assertThat(item.commonErrorType()).isEqualTo("边界条件遗漏");
        assertThat(item.commonRootCause()).isEqualTo("最新众数根因：未检查空边界");
        assertThat(item.relatedTriplesJson()).contains("上点与离点");
    }
}
