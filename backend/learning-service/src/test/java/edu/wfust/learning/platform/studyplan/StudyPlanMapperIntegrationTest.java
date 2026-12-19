package edu.wfust.learning.platform.studyplan;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.mapper.StudyPlanMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.assertThat;

@SpringJUnitConfig(StudyPlanMapperIntegrationTest.Config.class)
class StudyPlanMapperIntegrationTest {
    @Configuration(proxyBeanMethods=false)
    @MapperScan(basePackageClasses=StudyPlanMapper.class, annotationClass=org.apache.ibatis.annotations.Mapper.class)
    static class Config {
        @Bean DataSource dataSource(){var ds=new JdbcDataSource();ds.setURL("jdbc:h2:mem:study-plan-mapper;MODE=MySQL;DB_CLOSE_DELAY=-1");return ds;}
        @Bean SqlSessionFactory sqlSessionFactory(DataSource ds)throws Exception{
            var factory=new MybatisSqlSessionFactoryBean();factory.setDataSource(ds);
            var config=new com.baomidou.mybatisplus.core.MybatisConfiguration();config.setMapUnderscoreToCamelCase(true);factory.setConfiguration(config);
            return factory.getObject();
        }
    }
    @Autowired DataSource dataSource;
    @Autowired StudyPlanMapper mapper;

    @BeforeEach void schema(){
        String sql="""
            DROP ALL OBJECTS;
            CREATE TABLE course(id BIGINT PRIMARY KEY,name VARCHAR(120),enabled BOOLEAN);
            CREATE TABLE course_chapter(id BIGINT PRIMARY KEY,course_id BIGINT,name VARCHAR(120),sort_order INT);
            CREATE TABLE knowledge_point(id BIGINT PRIMARY KEY,course_id BIGINT,name VARCHAR(160),enabled BOOLEAN);
            CREATE TABLE course_study_section(id BIGINT PRIMARY KEY,course_id BIGINT,chapter_id BIGINT,knowledge_point_id BIGINT,title VARCHAR(160),sort_order INT);
            CREATE TABLE course_study_progress(user_id BIGINT,section_id BIGINT,completed BOOLEAN);
            CREATE TABLE quiz_question(id BIGINT PRIMARY KEY,course_id BIGINT,knowledge_point_id BIGINT,stem VARCHAR(500),difficulty INT,enabled BOOLEAN);
            CREATE TABLE wrong_question(id BIGINT PRIMARY KEY,user_id BIGINT,question_id BIGINT,status VARCHAR(24));
            CREATE TABLE daily_study_plan(id BIGINT AUTO_INCREMENT PRIMARY KEY,user_id BIGINT,plan_date DATE,budget_minutes SMALLINT,updated_at TIMESTAMP(6));
            CREATE TABLE daily_study_task(id BIGINT AUTO_INCREMENT PRIMARY KEY,plan_id BIGINT,user_id BIGINT,task_type VARCHAR(16),target_id BIGINT,target_title VARCHAR(300),target_detail VARCHAR(500),minutes SMALLINT,reason VARCHAR(300),state VARCHAR(16),sort_order SMALLINT,course_id BIGINT,completed_at TIMESTAMP(6),UNIQUE KEY uk_daily_task_plan_target(plan_id,task_type,target_id));
            INSERT INTO course VALUES(1,'软件工程',TRUE),(2,'停用课程',FALSE);
            INSERT INTO course_chapter VALUES(2,1,'需求分析',1);
            INSERT INTO knowledge_point VALUES(3,1,'数据流图',TRUE),(4,2,'旧知识点',FALSE);
            INSERT INTO course_study_section VALUES(4,1,2,3,'学习需求分析',1);
            INSERT INTO quiz_question VALUES(51,1,3,'DFD 加工怎么命名？',2,TRUE),(52,2,4,'已停用题目',1,FALSE);
            INSERT INTO wrong_question VALUES(61,7,51,'UNMASTERED'),(62,7,51,'MASTERED'),(63,8,51,'UNMASTERED');
            """;
        new ResourceDatabasePopulator(new org.springframework.core.io.ByteArrayResource(sql.getBytes(java.nio.charset.StandardCharsets.UTF_8))).execute(dataSource);
    }

    @Test void mapsReadingCandidateColumnsToTheCandidateResult(){
        var result=mapper.readingCandidates(7L);
        assertThat(result).singleElement().satisfies(candidate->{
            assertThat(candidate.getTargetId()).isEqualTo(4L);
            assertThat(candidate.getCourseId()).isEqualTo(1L);
            assertThat(candidate.getTitle()).isEqualTo("学习需求分析");
        });
    }

    @Test void deletePendingPreservesCustomAssistantTasksAndResolvesOwnedEnabledTargetsInH2MySqlMode() {
        var today = java.time.LocalDate.of(2026, 12, 1);
        mapper.savePlan(new StudyPlanMapper.PlanRow(null, 7L, today, 30));
        var plan = mapper.findPlan(7L, today);
        assertThat(plan).isNotNull();

        mapper.insertTask(new StudyPlanMapper.TaskRow(null, plan.id(), 7L, "READING", 4L, "学习需求分析", "软件工程 · 需求分析", 15, "课程小节尚未标记完成", "PENDING", 1, 1L));
        mapper.insertTask(new StudyPlanMapper.TaskRow(null, plan.id(), 7L, "PRACTICE", 51L, "DFD 加工怎么命名？", "数据流图", 10, "助教建议 · 巩固核心薄弱概念", "PENDING", 2, 1L));

        int deleted = mapper.deletePending(7L, plan.id());
        assertThat(deleted).isEqualTo(1);
        var remaining = mapper.tasks(7L, plan.id());
        assertThat(remaining).singleElement().satisfies(task -> {
            assertThat(task.type()).isEqualTo("PRACTICE");
            assertThat(task.reason()).startsWith("助教建议 · ");
        });

        assertThat(mapper.findReadingTarget(4L)).isNotNull();
        assertThat(mapper.findFirstReadingTargetByKnowledgePoint(3L)).isNotNull();
        assertThat(mapper.findPracticeTarget(51L)).isNotNull();
        assertThat(mapper.findPracticeTarget(52L)).isNull();
        assertThat(mapper.findFirstPracticeTargetByKnowledgePoint(3L)).isNotNull();
        assertThat(mapper.findOwnedReviewTarget(7L, 61L)).isNotNull();
        assertThat(mapper.findOwnedReviewTarget(7L, 62L)).isNull();
        assertThat(mapper.findOwnedReviewTarget(7L, 63L)).isNull();
        assertThat(mapper.findTaskByTypeAndTarget(7L, plan.id(), "PRACTICE", 51L)).isNotNull();
    }

    @Test void unlockedKnowledgePointIdsUsesPeakOrCurrentMasteryInH2MySqlMode() {
        String masterySql = """
            CREATE TABLE knowledge_mastery(
                id BIGINT AUTO_INCREMENT PRIMARY KEY,
                user_id BIGINT NOT NULL,
                knowledge_point_id BIGINT NOT NULL,
                mastery_score DECIMAL(5,2) NOT NULL DEFAULT 0.00,
                peak_mastery DECIMAL(5,2) NOT NULL DEFAULT 0.00
            );
            INSERT INTO knowledge_mastery(user_id, knowledge_point_id, mastery_score, peak_mastery) VALUES
                (7, 101, 45.00, 68.00),
                (7, 102, 62.00, 50.00),
                (7, 103, 55.00, 59.99),
                (8, 104, 90.00, 90.00);
            """;
        new ResourceDatabasePopulator(new org.springframework.core.io.ByteArrayResource(masterySql.getBytes(java.nio.charset.StandardCharsets.UTF_8))).execute(dataSource);

        var unlocked = mapper.unlockedKnowledgePointIds(7L);
        assertThat(unlocked).containsExactlyInAnyOrder(101L, 102L);
    }
}
