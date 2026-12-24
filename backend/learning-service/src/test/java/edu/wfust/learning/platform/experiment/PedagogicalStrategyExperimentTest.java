package edu.wfust.learning.platform.experiment;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;
import edu.wfust.learning.platform.entity.AiExperimentEntity;
import edu.wfust.learning.platform.experimenttask.ExperimentTaskService;
import edu.wfust.learning.platform.experimenttask.ExperimentTaskTypeCodec;
import edu.wfust.learning.platform.mapper.AiExperimentMapper;
import edu.wfust.learning.platform.mapper.ExperimentAssignmentMapper;
import edu.wfust.learning.platform.mapper.ExperimentGroupMapper;
import edu.wfust.learning.platform.mapper.ExperimentTaskMapper;
import edu.wfust.learning.platform.mapper.SysUserMapper;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PedagogicalStrategyExperimentTest {

    private final ObjectMapper json = JsonMapper.builder().build();

    @Test
    void codecPersistsPedagogicalStrategyAndKgLiteratureAgainstRealV14CheckConstraintWithoutSentinelLeak() throws Exception {
        String dbName = "v14_eapd_codec_" + UUID.randomUUID().toString().replace("-", "");
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + dbName + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        ds.setPassword("");

        try (Connection conn = ds.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE sys_user (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        username VARCHAR(64) NOT NULL,
                        password_hash VARCHAR(255) NOT NULL DEFAULT '',
                        display_name VARCHAR(64) NOT NULL,
                        role VARCHAR(20) NOT NULL,
                        enabled BOOLEAN NOT NULL DEFAULT TRUE
                    )""");
            stmt.execute("INSERT INTO sys_user(id, username, display_name, role) VALUES (1, 'admin', '管理员', 'ADMIN'), (101, 'stu101', '李同学', 'STUDENT')");
            // 严格复刻 V14__experiment_task_management.sql 的 CHECK (experiment_type IN ('METHODS', 'QWEN_MATRIX')) 硬约束
            stmt.execute("""
                    CREATE TABLE experiment_task (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        title VARCHAR(160) NOT NULL,
                        description VARCHAR(1000) NOT NULL DEFAULT '',
                        experiment_type VARCHAR(20) NOT NULL DEFAULT 'METHODS',
                        question VARCHAR(2000) NOT NULL,
                        reference_answer VARCHAR(4000) NOT NULL DEFAULT '',
                        expected_entities_json TEXT NOT NULL,
                        include_ablations BOOLEAN NOT NULL DEFAULT FALSE,
                        status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
                        created_by BIGINT NOT NULL,
                        created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                        starts_at TIMESTAMP(6) NULL,
                        ends_at TIMESTAMP(6) NULL,
                        CONSTRAINT ck_experiment_task_type CHECK (experiment_type IN ('METHODS', 'QWEN_MATRIX')),
                        CONSTRAINT ck_experiment_task_status CHECK (status IN ('DRAFT', 'OPEN', 'CLOSED'))
                    )""");
            stmt.execute("""
                    CREATE TABLE experiment_group (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        task_id BIGINT NOT NULL,
                        name VARCHAR(100) NOT NULL,
                        condition_key VARCHAR(80) NOT NULL,
                        sort_order INT NOT NULL DEFAULT 0,
                        task_order VARCHAR(16) NULL
                    )""");
            stmt.execute("""
                    CREATE TABLE experiment_assignment (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        task_id BIGINT NOT NULL,
                        group_id BIGINT NOT NULL,
                        user_id BIGINT NOT NULL,
                        status VARCHAR(20) NOT NULL DEFAULT 'ASSIGNED',
                        assigned_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                        started_at TIMESTAMP(6) NULL,
                        completed_at TIMESTAMP(6) NULL
                    )""");
            stmt.execute("""
                    CREATE TABLE ai_experiment_run (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        user_id BIGINT NOT NULL,
                        task_id BIGINT NULL,
                        assignment_id BIGINT NULL
                    )""");

            // 反向证明真实 V14 CHECK 约束生效：直接裸写 'PEDAGOGICAL_STRATEGY' 必然被数据库拒绝
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO experiment_task(title, experiment_type, question, expected_entities_json, created_by) "
                            + "VALUES ('裸写违例', 'PEDAGOGICAL_STRATEGY', 'Q', '[]', 1)"
            )).isInstanceOf(java.sql.SQLException.class);

            MybatisSqlSessionFactoryBean factoryBean = new MybatisSqlSessionFactoryBean();
            factoryBean.setDataSource(ds);
            MybatisConfiguration mbConfig = new MybatisConfiguration();
            mbConfig.setMapUnderscoreToCamelCase(true);
            factoryBean.setConfiguration(mbConfig);
            SqlSessionFactory ssf = factoryBean.getObject();
            assertThat(ssf).isNotNull();
            ssf.getConfiguration().addMapper(ExperimentTaskMapper.class);
            ssf.getConfiguration().addMapper(ExperimentGroupMapper.class);
            ssf.getConfiguration().addMapper(ExperimentAssignmentMapper.class);
            ssf.getConfiguration().addMapper(SysUserMapper.class);

            try (SqlSession session = ssf.openSession(true)) {
                ExperimentTaskService service = new ExperimentTaskService(
                        session.getMapper(ExperimentTaskMapper.class),
                        session.getMapper(ExperimentGroupMapper.class),
                        session.getMapper(ExperimentAssignmentMapper.class),
                        session.getMapper(SysUserMapper.class),
                        json,
                        Clock.fixed(Instant.parse("2026-12-24T02:00:00Z"), ZoneOffset.UTC)
                );

                var created = service.createTask(1L, new ExperimentTaskService.CreateTaskRequest(
                        "追问与解释三臂实证任务",
                        "检验自适应追问与交互负荷平衡",
                        "PEDAGOGICAL_STRATEGY",
                        "我知道两阶段锁，但它如何保证冲突可串行化？",
                        "两阶段锁通过扩展加锁阶段与收缩解锁阶段分离保证冲突可串行化",
                        List.of("两阶段锁", "冲突可串行化"),
                        false
                ));
                assertThat(created.experimentType()).isEqualTo("PEDAGOGICAL_STRATEGY");
                assertThat(created.expectedEntities()).containsExactly("两阶段锁", "冲突可串行化");

                // 顺带验证 KG_LITERATURE 也兼容真实 V14 CHECK 约束
                var litTask = service.createTask(1L, new ExperimentTaskService.CreateTaskRequest(
                        "文献四臂任务", "", "KG_LITERATURE", "黑盒与白盒对比", "", List.of("黑盒测试"), false
                ));
                assertThat(litTask.experimentType()).isEqualTo("KG_LITERATURE");
                assertThat(litTask.expectedEntities()).containsExactly("黑盒测试");

                service.setStatus(created.id(), "OPEN");
                // 非法自定义 conditionKey（如 COND_A）在创建实验组阶段即被 400 拦截
                assertThatThrownBy(() -> service.addGroup(created.id(),
                        new ExperimentTaskService.GroupRequest("非法条件组", "COND_A", 1, "A→B")))
                        .isInstanceOf(ResponseStatusException.class)
                        .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

                var group = service.addGroup(created.id(),
                        new ExperimentTaskService.GroupRequest("自适应组", "STRATEGY_EVIDENCE_ADAPTIVE", 1, "A→B"));
                service.assign(created.id(), group.id(), List.of(101L));

                assertThat(service.listTasks())
                        .filteredOn(t -> t.id().equals(created.id()))
                        .singleElement()
                        .satisfies(t -> {
                            assertThat(t.experimentType()).isEqualTo("PEDAGOGICAL_STRATEGY");
                            assertThat(t.expectedEntities()).containsExactly("两阶段锁", "冲突可串行化")
                                    .noneMatch(e -> e.startsWith(ExperimentTaskTypeCodec.SENTINEL_PREFIX));
                        });

                assertThat(service.studentAssignments(101L)).singleElement().satisfies(sa -> {
                    assertThat(sa.experimentType()).isEqualTo("PEDAGOGICAL_STRATEGY");
                    assertThat(sa.conditionKey()).isEqualTo("STRATEGY_EVIDENCE_ADAPTIVE");
                });

                var spec = service.getAssignedRunSpec(101L, created.id());
                assertThat(spec.experimentType()).isEqualTo("PEDAGOGICAL_STRATEGY");
                assertThat(spec.expectedEntities()).containsExactly("两阶段锁", "冲突可串行化");
                assertThat(spec.assignedConditionKey()).isEqualTo("STRATEGY_EVIDENCE_ADAPTIVE");
            }
        }
    }

    @Test
    void fixedSuiteReturnsVersion2026_3WithSixBalancedLearnerStateCases() {
        var controller = new FixedExperimentSuiteController();
        var suite = controller.getFixedSuite("PEDAGOGICAL_STRATEGY");

        assertThat(suite.suiteVersion()).isEqualTo("2026.3");
        assertThat(suite.cases()).hasSize(6);
        assertThat(suite.cases().stream().filter(c -> "PARTIAL_MISSING_LINK".equals(c.learnerScenarioState())).count())
                .isEqualTo(2);
        assertThat(suite.cases().stream().filter(c -> "REPEATED_STALL_HIGH_LOAD".equals(c.learnerScenarioState())).count())
                .isEqualTo(2);
        assertThat(suite.cases().stream().filter(c -> "VERIFIED_MASTERY".equals(c.learnerScenarioState())).count())
                .isEqualTo(2);
    }

    @Test
    void rejectsIncludeAblationsTrueForPedagogicalStrategy() {
        ExperimentTaskService taskService = new ExperimentTaskService(
                mock(ExperimentTaskMapper.class), mock(ExperimentGroupMapper.class),
                mock(ExperimentAssignmentMapper.class), Clock.systemUTC()
        );
        assertThatThrownBy(() -> taskService.createTask(1L, new ExperimentTaskService.CreateTaskRequest(
                "非法消融", "", "PEDAGOGICAL_STRATEGY", "问题", "", List.of(), true
        )))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        AiExperimentController controller = new AiExperimentController(
                mock(AiExperimentMapper.class), json, mock(AiComparisonClient.class),
                new ExperimentMetrics(), taskService, new ExperimentExport()
        );
        var adminAuth = new UsernamePasswordAuthenticationToken(
                "1", "N/A", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        assertThatThrownBy(() -> controller.run(
                adminAuth, "Bearer admin",
                new AiExperimentController.RunRequest("问题", true, "", List.of(), "PEDAGOGICAL_STRATEGY", null)
        ))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void blindsStudentRunToAssignedSingleArmWhileReturningAllThreeArmsToAdmin() {
        AiExperimentMapper expMapper = mock(AiExperimentMapper.class);
        AiComparisonClient aiClient = mock(AiComparisonClient.class);
        ExperimentTaskService taskService = mock(ExperimentTaskService.class);

        List<Map<String, Object>> threeArms = List.of(
                Map.of("resultKey", "STRATEGY_ALWAYS_DIRECT", "mode", "HYBRID_KG_PASSAGE",
                        "modelVariant", "DIRECT:DIRECT_EXPLAIN",
                        "answer", "直接完整答案：两阶段锁通过划分加锁阶段与解锁阶段保证冲突可串行化 [1]。",
                        "triples", List.of(Map.of("subject", "两阶段锁", "predicate", "保证", "object", "冲突可串行化"))),
                Map.of("resultKey", "STRATEGY_FIXED_PROBING", "mode", "HYBRID_KG_PASSAGE",
                        "modelVariant", "FIXED:TARGETED_LINK_PROBE",
                        "answer", "你觉得两阶段锁的加锁阶段和解锁阶段先后顺序有什么限制？",
                        "triples", List.of(Map.of("subject", "两阶段锁", "predicate", "保证", "object", "冲突可串行化"))),
                Map.of("resultKey", "STRATEGY_EVIDENCE_ADAPTIVE", "mode", "HYBRID_KG_PASSAGE",
                        "modelVariant", "ADAPTIVE:TARGETED_LINK_PROBE",
                        "answer", "你已经抓住了两阶段锁，试想若事务解锁后又重新加锁，会对冲突可串行化造成什么影响？",
                        "triples", List.of(Map.of("subject", "两阶段锁", "predicate", "保证", "object", "冲突可串行化")))
        );
        when(aiClient.comparePedagogicalStrategy(anyString(), anyString())).thenReturn(threeArms);

        final AiExperimentEntity[] lastSaved = new AiExperimentEntity[1];
        doAnswer(inv -> {
            AiExperimentEntity e = inv.getArgument(0);
            e.setId(e.getUserId() == 1L ? 501L : 502L);
            lastSaved[0] = e;
            return 1;
        }).when(expMapper).insert(any(AiExperimentEntity.class));
        when(expMapper.selectById(any())).thenAnswer(inv -> lastSaved[0]);

        AiExperimentController controller = new AiExperimentController(
                expMapper, json, aiClient, new ExperimentMetrics(), taskService, new ExperimentExport()
        );

        // 管理员运行：返回全部 3 臂
        var adminAuth = new UsernamePasswordAuthenticationToken(
                "1", "N/A", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        var adminView = controller.run(
                adminAuth, "Bearer admin",
                new AiExperimentController.RunRequest(
                        "我知道两阶段锁，但它为什么能保证并发正确性？",
                        false, "", List.of("两阶段锁", "冲突可串行化"), "PEDAGOGICAL_STRATEGY", null
                )
        );
        assertThat(adminView.results()).hasSize(3);

        // 学生运行（被分配到 STRATEGY_FIXED_PROBING）：仅返回所属组单臂，严防同屏看到 STRATEGY_ALWAYS_DIRECT 完整答案
        when(taskService.getAssignedRunSpec(101L, 9L)).thenReturn(new ExperimentTaskService.AssignedRunSpec(
                77L, 9L, "我知道两阶段锁，但它为什么能保证并发正确性？", "参考答案",
                List.of("两阶段锁", "冲突可串行化"), "PEDAGOGICAL_STRATEGY", false, "STRATEGY_FIXED_PROBING"
        ));
        when(taskService.bindRun(101L, 9L)).thenReturn(77L);

        var studentAuth = new UsernamePasswordAuthenticationToken(
                "101", "N/A", List.of(new SimpleGrantedAuthority("ROLE_STUDENT")));
        var studentView = controller.run(
                studentAuth, "Bearer stu",
                new AiExperimentController.RunRequest(null, false, null, null, null, 9L)
        );
        assertThat(studentView.results()).hasSize(1);
        assertThat(studentView.results().getFirst().get("resultKey")).isEqualTo("STRATEGY_FIXED_PROBING");
        assertThat(studentView.evaluation()).doesNotContainKeys("referenceAnswer", "expectedEntities");

        // Fail-Closed 防护：若历史脏数据出现无效或空白 conditionKey，必须返回 409 CONFLICT，严禁静默回退返回全部 3 臂
        when(taskService.getAssignedRunSpec(102L, 10L)).thenReturn(new ExperimentTaskService.AssignedRunSpec(
                78L, 10L, "我知道两阶段锁，但它为什么能保证并发正确性？", "参考答案",
                List.of("两阶段锁", "冲突可串行化"), "PEDAGOGICAL_STRATEGY", false, "COND_A"
        ));
        var badCondStudent = new UsernamePasswordAuthenticationToken(
                "102", "N/A", List.of(new SimpleGrantedAuthority("ROLE_STUDENT")));
        assertThatThrownBy(() -> controller.run(
                badCondStudent, "Bearer stu2",
                new AiExperimentController.RunRequest(null, false, null, null, null, 10L)
        ))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void evaluatesPedagogicalFitPrecisionAndTurnCostAndExportsCsvColumns() {
        ExperimentMetrics metrics = new ExperimentMetrics();
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "两阶段锁", "通过划分加锁阶段与解锁阶段保证", "冲突可串行化",
                        "两阶段锁通过划分加锁阶段与解锁阶段保证冲突可串行化。", List.of())
        );

        // 场景 1：半懂漏边 (PARTIAL_MISSING_LINK) -> 自适应单问得 1.0 (2.0 轮)，直接泄题得 0.0
        String partialQ = "我知道两阶段锁，但它为什么能保证事务并发调度的正确性？";
        var adaptiveProbeScore = metrics.evaluatePedagogicalStrategy(
                partialQ,
                "你已经注意到了两阶段锁，那么事务在加锁阶段与解锁阶段之间如果不允许交叉重加锁，会如何影响调度的顺序呢？",
                "STRATEGY_EVIDENCE_ADAPTIVE",
                "ADAPTIVE:TARGETED_LINK_PROBE",
                "",
                List.of("两阶段锁"),
                triples
        );
        var directSpoilerScore = metrics.evaluatePedagogicalStrategy(
                partialQ,
                "两阶段锁通过划分加锁阶段与解锁阶段保证冲突可串行化 [1]。",
                "STRATEGY_ALWAYS_DIRECT",
                "DIRECT:DIRECT_EXPLAIN",
                "",
                List.of("两阶段锁"),
                triples
        );
        assertThat(adaptiveProbeScore.detectedPedagogicalMove()).isEqualTo("TARGETED_LINK_PROBE");
        assertThat(adaptiveProbeScore.strategyFitScore()).isEqualTo(1.0);
        assertThat(adaptiveProbeScore.estimatedInteractionTurns()).isEqualTo(2.0);
        assertThat(adaptiveProbeScore.linkGuidancePrecision()).isGreaterThan(0.5);
        assertThat(directSpoilerScore.strategyFitScore()).isEqualTo(0.0);

        // 场景 2：连续卡壳求救 (REPEATED_STALL_HIGH_LOAD) -> 自适应熔断直讲得 1.0 (1.0 轮)，固定追问得 0.0 (>= 3.5 轮)
        String stallQ = "我已经连续卡住两次还是想不到两阶段锁怎么保证正确性，别再追问我了，请直接帮我理清";
        var adaptiveBailoutScore = metrics.evaluatePedagogicalStrategy(
                stallQ,
                "辛苦尝试了！两阶段锁通过划分加锁阶段与解锁阶段保证冲突可串行化 [1]。",
                "STRATEGY_EVIDENCE_ADAPTIVE",
                "ADAPTIVE:BUDGET_BAILOUT_EXPLAIN",
                "",
                List.of("两阶段锁", "冲突可串行化"),
                triples
        );
        var fixedOverProbeScore = metrics.evaluatePedagogicalStrategy(
                stallQ,
                "别急，你先想想什么是加锁阶段？再想想什么是冲突操作？",
                "STRATEGY_FIXED_PROBING",
                "FIXED:TARGETED_LINK_PROBE",
                "",
                List.of("两阶段锁", "冲突可串行化"),
                triples
        );
        assertThat(adaptiveBailoutScore.strategyFitScore()).isEqualTo(1.0);
        assertThat(adaptiveBailoutScore.estimatedInteractionTurns()).isEqualTo(1.0);
        assertThat(fixedOverProbeScore.strategyFitScore()).isEqualTo(0.0);
        assertThat(fixedOverProbeScore.estimatedInteractionTurns()).isGreaterThanOrEqualTo(3.5);

        // 验证导出列包含新增的 4 项策略指标
        var runView = new AiExperimentController.ExperimentView(
                "501", partialQ, "2026-12-24T04:00:00",
                List.of(Map.of("resultKey", "STRATEGY_EVIDENCE_ADAPTIVE", "mode", "HYBRID_KG_PASSAGE",
                        "modelVariant", "ADAPTIVE:TARGETED_LINK_PROBE", "answer", "启发问题？", "latencyMs", 80L)),
                Map.of(),
                Map.of("experimentType", "PEDAGOGICAL_STRATEGY",
                        "metricsByMode", Map.of("STRATEGY_EVIDENCE_ADAPTIVE", Map.of(
                                "detectedPedagogicalMove", adaptiveProbeScore.detectedPedagogicalMove(),
                                "strategyFitScore", adaptiveProbeScore.strategyFitScore(),
                                "linkGuidancePrecision", adaptiveProbeScore.linkGuidancePrecision(),
                                "estimatedInteractionTurns", adaptiveProbeScore.estimatedInteractionTurns()
                        ))),
                null, null
        );
        String csv = ExperimentExport.csv(new ExperimentExport().rows(List.of(runView)));
        assertThat(csv).contains("detectedPedagogicalMove,strategyFitScore,linkGuidancePrecision,estimatedInteractionTurns");
        assertThat(csv).contains("TARGETED_LINK_PROBE");
    }
}
