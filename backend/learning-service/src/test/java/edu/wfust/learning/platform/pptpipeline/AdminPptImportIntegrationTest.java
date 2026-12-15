package edu.wfust.learning.platform.pptpipeline;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.admin.AdminService;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.config.ApiExceptionHandler;
import edu.wfust.learning.platform.config.SecurityConfig;
import edu.wfust.learning.platform.config.TraceIdFilter;
import edu.wfust.learning.platform.knowledge.PythonGraphClient;
import edu.wfust.learning.platform.mapper.AdminPptBootstrapMapper;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.QuestionBankImportMapper;
import edu.wfust.learning.platform.mapper.QuestionBankVersionMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.security.JwtAuthenticationFilter;
import edu.wfust.learning.platform.security.JwtService;
import edu.wfust.learning.platform.security.TokenRevocationService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClientException;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(AdminPptImportIntegrationTest.Config.class)
@WebAppConfiguration
class AdminPptImportIntegrationTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, TraceIdFilter.class, ApiExceptionHandler.class})
    @MapperScan(basePackageClasses = {AdminPptBootstrapMapper.class}, annotationClass = org.apache.ibatis.annotations.Mapper.class)
    static class Config {
        @Bean
        DataSource dataSource() {
            var ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:ppt_import_" + UUID.randomUUID().toString().replace("-", "") + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
            return ds;
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource ds) {
            return new DataSourceTransactionManager(ds);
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

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder().build();
        }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            StringRedisTemplate tpl = mock(StringRedisTemplate.class);
            @SuppressWarnings("unchecked")
            ValueOperations<String, String> ops = mock(ValueOperations.class);
            when(tpl.opsForValue()).thenReturn(ops);
            return tpl;
        }

        @Bean
        RedisCacheClient redisCacheClient(StringRedisTemplate tpl, ObjectMapper json) {
            return new RedisCacheClient(tpl, json, true);
        }

        @Bean
        PythonGraphClient pythonGraphClient() {
            return mock(PythonGraphClient.class);
        }

        @Bean
        AdminService adminService(
                CourseMapper courses,
                QuizQuestionMapper questions,
                KnowledgePointMapper points,
                ObjectMapper json,
                ObjectProvider<RedisCacheClient> cacheProvider
        ) {
            return new AdminService(courses, questions, points, json, cacheProvider);
        }

        @Bean
        AdminPptImportService adminPptImportService(
                CourseMapper courses,
                KnowledgePointMapper points,
                QuizQuestionMapper questions,
                QuestionBankVersionMapper versions,
                QuestionBankImportMapper imports,
                AdminPptBootstrapMapper bootstrapMapper,
                AdminService adminService,
                PythonGraphClient graphClient,
                ObjectProvider<RedisCacheClient> cacheProvider,
                ObjectMapper json,
                ObjectProvider<PlatformTransactionManager> txProvider
        ) {
            Clock fixedClock = Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"), ZoneOffset.UTC);
            return new AdminPptImportService(
                    courses, points, questions, versions, imports, bootstrapMapper, adminService, graphClient,
                    cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                    json, fixedClock, new org.springframework.transaction.support.TransactionTemplate(txProvider.getObject())
            );
        }

        @Bean
        AdminPptImportController adminPptImportController(AdminPptImportService service) {
            return new AdminPptImportController(service);
        }

        @Bean
        JwtAuthenticationFilter jwtAuthenticationFilter() {
            JwtService jwt = mock(JwtService.class);
            Claims studentClaims = Jwts.claims().subject("101").add("role", "STUDENT").build();
            Claims adminClaims = Jwts.claims().subject("3").add("role", "ADMIN").build();
            when(jwt.parse("student-jwt")).thenReturn(studentClaims);
            when(jwt.parse("admin-jwt")).thenReturn(adminClaims);
            return new JwtAuthenticationFilter(jwt, (ObjectProvider<TokenRevocationService>) null);
        }
    }

    @Autowired WebApplicationContext wac;
    @Autowired TraceIdFilter traceIdFilter;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired PythonGraphClient graphClient;
    @Autowired ObjectMapper json;

    MockMvc mvc;

    @BeforeEach
    void initSchema() {
        reset(graphClient, redis);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        jdbc.execute("""
            DROP ALL OBJECTS;
            CREATE TABLE sys_user (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                username VARCHAR(60) NOT NULL UNIQUE,
                password_hash VARCHAR(100) NOT NULL,
                display_name VARCHAR(80) NOT NULL,
                role VARCHAR(20) NOT NULL DEFAULT 'STUDENT',
                enabled TINYINT(1) NOT NULL DEFAULT 1
            );
            CREATE TABLE course (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                code VARCHAR(40) NOT NULL,
                name VARCHAR(120) NOT NULL,
                term VARCHAR(40) NOT NULL,
                description VARCHAR(500) NOT NULL,
                graph_space_id INT NOT NULL DEFAULT 3,
                enabled TINYINT(1) NOT NULL DEFAULT 1,
                UNIQUE KEY uk_course_code_term (code, term)
            );
            CREATE TABLE teaching_dashboard_config (
                course_id BIGINT NOT NULL PRIMARY KEY,
                default_days SMALLINT NOT NULL DEFAULT 7,
                enabled BOOLEAN NOT NULL DEFAULT TRUE,
                CONSTRAINT fk_td_cfg_course FOREIGN KEY (course_id) REFERENCES course(id) ON DELETE CASCADE
            );
            CREATE TABLE course_chapter (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                course_id BIGINT NOT NULL,
                name VARCHAR(120) NOT NULL,
                description VARCHAR(500) NOT NULL DEFAULT '',
                sort_order INT NOT NULL DEFAULT 0,
                CONSTRAINT fk_ch_course FOREIGN KEY (course_id) REFERENCES course(id) ON DELETE CASCADE
            );
            CREATE TABLE knowledge_point (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                course_id BIGINT NOT NULL,
                chapter_id BIGINT NULL,
                name VARCHAR(160) NOT NULL,
                graph_entity VARCHAR(200) NOT NULL,
                description VARCHAR(800) NOT NULL DEFAULT '',
                prerequisites_json JSON NULL,
                sort_order INT NOT NULL DEFAULT 0,
                enabled TINYINT(1) NOT NULL DEFAULT 1,
                UNIQUE KEY uk_knowledge_course_graph_entity (course_id, graph_entity),
                CONSTRAINT fk_kp_course FOREIGN KEY (course_id) REFERENCES course(id) ON DELETE CASCADE,
                CONSTRAINT fk_kp_chapter FOREIGN KEY (chapter_id) REFERENCES course_chapter(id) ON DELETE SET NULL
            );
            CREATE TABLE course_study_section (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                course_id BIGINT NOT NULL,
                chapter_id BIGINT NOT NULL,
                knowledge_point_id BIGINT NOT NULL UNIQUE,
                title VARCHAR(160) NOT NULL,
                objectives_json TEXT NOT NULL,
                content_json MEDIUMTEXT NOT NULL,
                resources_json TEXT NOT NULL,
                sort_order INT NOT NULL DEFAULT 0,
                CONSTRAINT fk_sec_course FOREIGN KEY (course_id) REFERENCES course(id) ON DELETE CASCADE,
                CONSTRAINT fk_sec_chapter FOREIGN KEY (chapter_id) REFERENCES course_chapter(id) ON DELETE CASCADE,
                CONSTRAINT fk_sec_point FOREIGN KEY (knowledge_point_id) REFERENCES knowledge_point(id) ON DELETE CASCADE
            );
            CREATE TABLE question_bank_version (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                course_id BIGINT NOT NULL,
                version_name VARCHAR(120) NOT NULL,
                status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
                source_filename VARCHAR(255) NOT NULL DEFAULT '',
                created_by BIGINT NOT NULL,
                created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                published_at TIMESTAMP(6) NULL,
                CONSTRAINT fk_qbv_course FOREIGN KEY (course_id) REFERENCES course(id) ON DELETE CASCADE,
                CONSTRAINT fk_qbv_user FOREIGN KEY (created_by) REFERENCES sys_user(id) ON DELETE RESTRICT
            );
            CREATE TABLE quiz_question (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                course_id BIGINT NOT NULL,
                knowledge_point_id BIGINT NULL,
                question_type VARCHAR(20) NOT NULL,
                stem TEXT NOT NULL,
                options_json JSON NULL,
                answer_json JSON NOT NULL,
                explanation TEXT NOT NULL,
                difficulty TINYINT NOT NULL DEFAULT 2,
                source VARCHAR(40) NOT NULL DEFAULT 'ADMIN',
                version_id BIGINT NULL,
                enabled TINYINT(1) NOT NULL DEFAULT 1,
                CONSTRAINT fk_qq_course FOREIGN KEY (course_id) REFERENCES course(id) ON DELETE CASCADE,
                CONSTRAINT fk_qq_kp FOREIGN KEY (knowledge_point_id) REFERENCES knowledge_point(id) ON DELETE SET NULL,
                CONSTRAINT fk_qq_ver FOREIGN KEY (version_id) REFERENCES question_bank_version(id) ON DELETE SET NULL
            );
            CREATE TABLE question_bank_import (
                id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                version_id BIGINT NOT NULL,
                source_filename VARCHAR(255) NOT NULL DEFAULT '',
                total_rows INT NOT NULL,
                success_count INT NOT NULL,
                error_count INT NOT NULL,
                error_details_json JSON NOT NULL,
                created_by BIGINT NOT NULL,
                created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                CONSTRAINT fk_qbi_ver FOREIGN KEY (version_id) REFERENCES question_bank_version(id) ON DELETE CASCADE,
                CONSTRAINT fk_qbi_user FOREIGN KEY (created_by) REFERENCES sys_user(id) ON DELETE RESTRICT
            );
            INSERT INTO sys_user (id, username, password_hash, display_name, role, enabled)
            VALUES (3, 'slp_admin', 'unused', '教研管理员', 'ADMIN', 1),
                   (101, 'student1', 'unused', '学生1', 'STUDENT', 1);
            """);

        mvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
    }

    private String validImportPayload(int targetSpaceId, String questionType) {
        return """
            {
              "mode": "CREATE_NEW",
              "targetSpaceId": %d,
              "courseCode": "SUBJ-PPT-101",
              "courseTitle": "软件体系结构与设计模式",
              "term": "2026 秋季",
              "description": "由 PPT 自动梳理的架构与设计模式课程",
              "sourceFilename": "architecture_ch2.pptx",
              "chapters": [
                {
                  "chapterTitle": "第 1 章 架构风格基础",
                  "description": "分层与事件驱动架构",
                  "sortOrder": 1,
                  "knowledgePoints": [
                    {
                      "tempKey": "kp-1",
                      "title": "分层架构",
                      "graphEntity": "分层架构",
                      "summary": "将系统按职责解耦为表现层、业务层与持久层。",
                      "prerequisitesTempKeys": [],
                      "objectives": ["掌握分层职责边界"],
                      "contentBlocks": [{"heading": "分层原理", "paragraphs": ["相邻层之间通过稳定接口协作。"]}],
                      "resources": [{"title": "讲义原文", "url": "", "description": "第 3 页"}]
                    },
                    {
                      "tempKey": "kp-2",
                      "title": "依赖倒置原则",
                      "graphEntity": "依赖倒置原则",
                      "summary": "高层模块不依赖低层模块的具体实现，二者共同依赖抽象。",
                      "prerequisitesTempKeys": ["kp-1"]
                    }
                  ]
                }
              ],
              "questionDrafts": [
                {
                  "knowledgePointTempKey": "kp-2",
                  "questionType": "%s",
                  "stem": "关于依赖倒置原则（DIP），哪项描述符合工程实践？",
                  "options": [
                    {"key": "A", "text": "高层模块与低层模块均应依赖抽象接口"},
                    {"key": "B", "text": "高层业务类应直接硬编码实例化底层数据库驱动"}
                  ],
                  "answer": ["A"],
                  "explanation": "依赖倒置要求面向抽象接口编程，从而隔离具体实现变化。",
                  "difficulty": 2
                }
              ],
              "triples": [
                {
                  "subject": "分层架构",
                  "predicate": "遵循",
                  "object": "依赖倒置原则",
                  "sourceDocument": "architecture_ch2.pptx",
                  "section": "第 1 章 架构风格基础",
                  "slideNumbers": [3, 4],
                  "evidenceQuote": "分层架构各层之间应遵循依赖倒置原则面向接口编程。",
                  "subjectName": "软件体系结构与设计模式"
                }
              ]
            }
            """.formatted(targetSpaceId, questionType);
    }

    @Test
    void roleBoundaryEnforces401And403AndSpace3Guard() throws Exception {
        String payload = validImportPayload(3, "SINGLE");
        mvc.perform(post("/api/admin/ppt-pipeline/import-course")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/admin/ppt-pipeline/import-course")
                        .header("Authorization", "Bearer student-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/admin/ppt-pipeline/import-course")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validImportPayload(2, "SINGLE")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(graphClient);
    }

    @Test
    void importCourseCommitsV24TablesAndRunsGraphUpsertOutsideTransactionWithCacheEviction() throws Exception {
        AtomicBoolean txActiveDuringGraphCall = new AtomicBoolean(true);
        when(graphClient.upsertTriples(eq(3), eq("软件体系结构与设计模式"), anyList())).thenAnswer(inv -> {
            txActiveDuringGraphCall.set(TransactionSynchronizationManager.isActualTransactionActive());
            return new PythonGraphClient.TriplesUpsertResponse(3, 2, 1, 0, List.of(), List.of("分层架构", "依赖倒置原则"));
        });

        String respBody = mvc.perform(post("/api/admin/ppt-pipeline/import-course")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validImportPayload(3, "SINGLE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.targetSpaceId").value(3))
                .andExpect(jsonPath("$.chaptersCreated").value(1))
                .andExpect(jsonPath("$.knowledgePointsCreated").value(2))
                .andExpect(jsonPath("$.sectionsCreated").value(2))
                .andExpect(jsonPath("$.questionVersionStatus").value("DRAFT"))
                .andExpect(jsonPath("$.questionsCreated").value(1))
                .andExpect(jsonPath("$.graphSyncStatus").value("SYNCED"))
                .andExpect(jsonPath("$.insertedVertices").value(2))
                .andExpect(jsonPath("$.insertedEdges").value(1))
                .andReturn().getResponse().getContentAsString();

        JsonNode tree = json.readTree(respBody);
        long courseId = tree.path("courseId").asLong();
        long versionId = tree.path("questionVersionId").asLong();
        assertThat(courseId).isPositive();
        assertThat(versionId).isPositive();
        assertThat(txActiveDuringGraphCall.get()).isFalse();

        // 核验全部 V24 表持久化约束
        assertThat(jdbc.queryForObject("SELECT graph_space_id FROM course WHERE id=?", Integer.class, courseId)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM teaching_dashboard_config WHERE course_id=?", Integer.class, courseId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM course_chapter WHERE course_id=?", Integer.class, courseId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM course_study_section WHERE course_id=?", Integer.class, courseId)).isEqualTo(2);

        Long kp1Id = jdbc.queryForObject("SELECT id FROM knowledge_point WHERE course_id=? AND graph_entity='分层架构'", Long.class, courseId);
        String kp2Prereqs = jdbc.queryForObject("SELECT prerequisites_json FROM knowledge_point WHERE course_id=? AND graph_entity='依赖倒置原则'", String.class, courseId);
        assertThat(kp2Prereqs).contains(String.valueOf(kp1Id));

        assertThat(jdbc.queryForObject("SELECT status FROM question_bank_version WHERE id=?", String.class, versionId)).isEqualTo("DRAFT");
        assertThat(jdbc.queryForObject("SELECT enabled FROM quiz_question WHERE version_id=?", Boolean.class, versionId)).isFalse();
        assertThat(jdbc.queryForObject("SELECT source FROM quiz_question WHERE version_id=?", String.class, versionId)).isEqualTo("PPT_PIPELINE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM question_bank_import WHERE version_id=?", Integer.class, versionId)).isEqualTo(1);

        // 核验 afterCommit 与 affectedEntities 缓存清理触发
        verify(redis).delete(RedisKeys.courseCatalog());
        verify(redis).delete(RedisKeys.graphEntity(3, "分层架构"));
        verify(redis).delete(RedisKeys.graphEntity(3, "依赖倒置原则"));
        verify(redis.opsForValue(), atLeastOnce()).set(eq(RedisKeys.catalogVersion()), anyString(), any(Duration.class));
        verify(redis.opsForValue(), atLeastOnce()).set(eq(RedisKeys.teachingDashboardVersion(courseId)), anyString(), any(Duration.class));
    }

    @Test
    void invalidQuestionPayloadRollsBackEntireTransactionWithoutCallingGraphOrEvictingCache() throws Exception {
        // MULTIPLE 类型但只填了 1 个正确答案，QuestionPayloadValidator 必须拦截并回滚全部课程/章节/版本建库
        mvc.perform(post("/api/admin/ppt-pipeline/import-course")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validImportPayload(3, "MULTIPLE")))
                .andExpect(status().isBadRequest());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM course", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM course_chapter", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM knowledge_point", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM course_study_section", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM question_bank_version", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quiz_question", Integer.class)).isZero();
        verifyNoInteractions(graphClient);
        verify(redis, never()).delete(anyString());
    }

    @Test
    void offlineGraphKeepsCommittedCourseIntactAndReturnsDegradedPendingExportTriples() throws Exception {
        when(graphClient.upsertTriples(anyInt(), anyString(), anyList()))
                .thenThrow(new RestClientException("NebulaGraph offline"));

        mvc.perform(post("/api/admin/ppt-pipeline/import-course")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validImportPayload(3, "SINGLE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.graphSyncStatus").value("DEGRADED_EXPORT_PENDING"))
                .andExpect(jsonPath("$.insertedEdges").value(0))
                .andExpect(jsonPath("$.pendingExportTriples.length()").value(1))
                .andExpect(jsonPath("$.pendingExportTriples[0].subject").value("分层架构"))
                .andExpect(jsonPath("$.pendingExportTriples[0].object").value("依赖倒置原则"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM course WHERE code='SUBJ-PPT-101'", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quiz_question WHERE enabled=FALSE", Integer.class)).isEqualTo(1);
    }
}
