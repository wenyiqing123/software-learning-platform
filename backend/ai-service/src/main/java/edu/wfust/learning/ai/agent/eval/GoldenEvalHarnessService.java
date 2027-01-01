package edu.wfust.learning.ai.agent.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.eval.GoldenEvalModels.CaseFailureDetail;
import edu.wfust.learning.ai.agent.eval.GoldenEvalModels.GoldenEvalEnvelope;
import edu.wfust.learning.ai.agent.eval.GoldenEvalModels.GoldenEvalReport;
import edu.wfust.learning.ai.agent.eval.GoldenEvalModels.SuiteEvalMetrics;
import edu.wfust.learning.ai.agent.routing.HybridTutorIntentRouter;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.runtime.AgentLoopState;
import edu.wfust.learning.ai.agent.runtime.AgentLoopStateMachine;
import edu.wfust.learning.ai.agent.runtime.AgentStopReason;
import edu.wfust.learning.ai.agent.runtime.ToolParameterValidator;
import edu.wfust.learning.ai.agent.scaffold.AclSafeRedisScaffoldStateStore;
import edu.wfust.learning.ai.agent.scaffold.AdaptiveMetacognitiveScaffoldPolicy;
import edu.wfust.learning.ai.agent.scaffold.LearnerScaffoldSignal;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldSessionState;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.faithfulness.CragEvidenceGate;
import edu.wfust.learning.common.faithfulness.CrossGraphTopologyAuditor;
import edu.wfust.learning.common.faithfulness.CrossGraphTopologyAuditor.CandidateTriple;
import edu.wfust.learning.common.faithfulness.CrossGraphTopologyAuditor.CrossGraphFinding;
import edu.wfust.learning.common.faithfulness.CrossGraphTopologyAuditor.ExistingTriple;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.FaithfulnessAuditReport;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.QualifierInput;
import edu.wfust.learning.common.faithfulness.KnowledgeFaithfulnessAuditor;
import edu.wfust.learning.common.pedagogy.BlackBoxTestLabEvaluator;
import edu.wfust.learning.common.pedagogy.CodeReviewClinicEvaluator;
import edu.wfust.learning.common.pedagogy.InteractiveDebugLabEvaluator;
import edu.wfust.learning.common.pedagogy.KgParsonsPuzzleEngine;
import edu.wfust.learning.common.pedagogy.PedagogicalRubricAuditor;
import edu.wfust.learning.common.pedagogy.ScaffoldingCollapseGuard;
import edu.wfust.learning.common.pedagogy.SrsAmbiguityClinicEvaluator;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.ReferenceEdge;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.StudentEdge;
import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder;
import edu.wfust.learning.common.pedagogy.FadedWorkedExampleSynthesizer;
import edu.wfust.learning.common.pedagogy.KgRubricEvaluator;
import edu.wfust.learning.common.pedagogy.KgRubricEvaluator.RubricTriple;
import edu.wfust.learning.common.pedagogy.MermaidModelingEvaluator;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.PedagogicalMove;
import edu.wfust.learning.common.pedagogy.KgMisconceptionInjector.TripleFact;
import edu.wfust.learning.common.pedagogy.VariantQuestionDraftSynthesizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 迹驱动智能体确定性黄金集离线回归评测引擎（Golden Eval Harness）。
 * 零外部 LLM Token 成本、零网络阻塞 IO，毫秒级直驱 6 大确定性核心模块共 54 例多学科基准用例，
 * 并以合规单键 slp:as:eval:latest（GET / SET EX 24h）持久化最新评测快照，供论文第 5 章实证导表。
 */
@Service
public class GoldenEvalHarnessService {
    private static final Logger log = LoggerFactory.getLogger(GoldenEvalHarnessService.class);
    static final String BENCHMARK_VERSION = "2026.8-Golden-126";
    static final Duration CACHE_TTL = Duration.ofHours(24);

    private final AgentScopeProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final Clock clock;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ReentrantLock evalLock = new ReentrantLock();
    private volatile GoldenEvalReport memoryLatest;

    public GoldenEvalHarnessService() {
        this(new AgentScopeProperties(), (StringRedisTemplate) null, Clock.systemUTC());
    }

    public GoldenEvalHarnessService(AgentScopeProperties properties, StringRedisTemplate redisTemplate) {
        this(properties, redisTemplate, Clock.systemUTC());
    }

    @Autowired
    public GoldenEvalHarnessService(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider
    ) {
        this(
                properties,
                redisProvider == null ? null : redisProvider.getIfAvailable(),
                Clock.systemUTC()
        );
    }

    public GoldenEvalHarnessService(
            AgentScopeProperties properties,
            StringRedisTemplate redisTemplate,
            Clock clock
    ) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.redisTemplate = redisTemplate;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public GoldenEvalEnvelope getLatest() {
        String key = redisKey();
        if (useRedis()) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                if (raw != null && !raw.isBlank()) {
                    GoldenEvalReport parsed = jsonMapper.readValue(raw, GoldenEvalReport.class);
                    if (parsed != null) {
                        this.memoryLatest = parsed;
                        return new GoldenEvalEnvelope(true, parsed);
                    }
                }
            } catch (Exception ex) {
                log.debug("Golden eval Redis GET degraded to memory (key={}): {}", key, ex.getMessage());
            }
        }
        GoldenEvalReport mem = this.memoryLatest;
        return mem == null ? GoldenEvalEnvelope.empty() : new GoldenEvalEnvelope(true, mem);
    }

    public GoldenEvalEnvelope runEvaluation() {
        evalLock.lock();
        try {
            long t0 = System.nanoTime();
            List<CaseFailureDetail> failures = new ArrayList<>();
            List<SuiteEvalMetrics> suites = new ArrayList<>(16);

            suites.add(runIntentRoutingSuite(failures));
            suites.add(runCragGateSuite(failures));
            suites.add(runKgFvaCounterfactualSuite(failures));
            suites.add(runRuntimeLoopGuardSuite(failures));
            suites.add(runEapdScaffoldSuite(failures));
            suites.add(runCrossGraphTopologySuite(failures));
            suites.add(runConceptMapSuite(failures));
            suites.add(runKgRubricSuite(failures));
            suites.add(runVariantAndMermaidSuite(failures));
            suites.add(runSeClinicAndFadedSuite(failures));
            suites.add(runBlackBoxTestLabSuite(failures));
            suites.add(runSrsAmbiguityClinicSuite(failures));
            suites.add(runKgParsonsPuzzleSuite(failures));
            suites.add(runMrBenchPedagogySuite(failures));
            suites.add(runInteractiveDebugLabSuite(failures));
            suites.add(runScaffoldingCollapseSuite(failures));

            int total = suites.stream().mapToInt(SuiteEvalMetrics::totalCases).sum();
            int passed = suites.stream().mapToInt(SuiteEvalMetrics::passedCases).sum();
            double passRate = total == 0 ? 0.0 : round4((double) passed / total);
            double macroF1 = suites.isEmpty()
                    ? 0.0
                    : round4(suites.stream().mapToDouble(SuiteEvalMetrics::f1Score).average().orElse(0.0));
            long elapsedMs = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);

            GoldenEvalReport report = new GoldenEvalReport(
                    BENCHMARK_VERSION,
                    Instant.ofEpochMilli(clock.millis()).toString(),
                    total,
                    passed,
                    passRate,
                    macroF1,
                    elapsedMs,
                    suites,
                    failures
            );
            persistLatest(report);
            return new GoldenEvalEnvelope(true, report);
        } finally {
            evalLock.unlock();
        }
    }

    private SuiteEvalMetrics runIntentRoutingSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        AgentScopeProperties props = new AgentScopeProperties();
        HybridTutorIntentRouter router = new HybridTutorIntentRouter(props, null, null, null);

        record IntentCase(String id, String desc, AnswerRequest req, TutorIntent expected) { }
        List<IntentCase> cases = List.of(
                new IntentCase("IR-01", "软件测试概念对比直答路由",
                        new AnswerRequest("什么是黑盒测试？它和白盒测试有什么核心区别？", QaMode.RANKED), TutorIntent.CONCEPT_QA),
                new IntentCase("IR-02", "计算机网络协议原理路由",
                        new AnswerRequest("请解释 TCP 三次握手的原理与核心流程", QaMode.RANKED), TutorIntent.CONCEPT_QA),
                new IntentCase("IR-03", "工作区 Markdown 讲义生成路由",
                        new AnswerRequest("请帮我整理一份软件测试高频面试题复习讲义 test-review.md", QaMode.RANKED), TutorIntent.DOC_AUTHORING),
                new IntentCase("IR-04", "显式 /doc 思维导图生成路由",
                        new AnswerRequest("/doc 生成一份 MySQL 索引分类思维导图 index.mmd", QaMode.RANKED), TutorIntent.DOC_AUTHORING),
                new IntentCase("IR-05", "本机授权文件对照图谱审阅路由",
                        new AnswerRequest("请结合课程图谱检查这份本地笔记", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(),
                                "eval-s1", false, null,
                                List.of(new AnswerRequest.LocalFileContextInput("os-notes.md", "md", "# 死锁四个必要条件", "sha256_demo"))),
                        TutorIntent.LOCAL_FILE_INSPECT),
                new IntentCase("IR-06", "显式本机文档修订意图路由",
                        new AnswerRequest("对照课程图谱检查文档表述", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(),
                                "eval-s2", false, "LOCAL_FILE_INSPECT", List.of()),
                        TutorIntent.LOCAL_FILE_INSPECT),
                new IntentCase("IR-07", "显式 /plan 多步学情规划路由",
                        new AnswerRequest("/plan 结合我的薄弱点制定一份数据结构复习计划", QaMode.RANKED), TutorIntent.DIAGNOSIS_AND_PLAN),
                new IntentCase("IR-08", "学情诊断与先修路径复合路由",
                        new AnswerRequest("分析我近期的错题掌握度并规划先修学习路径", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(),
                                "eval-s3", false, "DIAGNOSIS_AND_PLAN", List.of()),
                        TutorIntent.DIAGNOSIS_AND_PLAN),
                new IntentCase("IR-09", "HITL 学习笔记写入提案路由",
                        new AnswerRequest("帮我把黑盒测试的核心要点记一条笔记保存起来", QaMode.RANKED), TutorIntent.STUDY_ACTION_HITL),
                new IntentCase("IR-10", "HITL 概念闪卡创建提案路由",
                        new AnswerRequest("把这个核心概念创建闪卡保存", QaMode.RANKED), TutorIntent.STUDY_ACTION_HITL),
                new IntentCase("IR-11", "苏格拉底反问启发路由",
                        new AnswerRequest("请用苏格拉底启发式引导一步步反问我动态规划状态转移", QaMode.RANKED), TutorIntent.SOCRATIC_OR_FEYNMAN),
                new IntentCase("IR-12", "费曼以教促学自检路由",
                        new AnswerRequest("我想用费曼自检以教促学考考我对事务隔离级别的理解", QaMode.RANKED), TutorIntent.SOCRATIC_OR_FEYNMAN)
        );

        Map<TutorIntent, int[]> tpFpFn = new LinkedHashMap<>();
        for (TutorIntent intent : TutorIntent.values()) {
            tpFpFn.put(intent, new int[3]);
        }
        int passed = 0;
        for (IntentCase c : cases) {
            TutorIntent actual = router.route(c.req(), null).intent();
            if (actual == c.expected()) {
                passed++;
                tpFpFn.get(c.expected())[0]++;
            } else {
                tpFpFn.get(c.expected())[2]++;
                tpFpFn.get(actual)[1]++;
                failures.add(new CaseFailureDetail(c.id(), "INTENT_ROUTING", c.desc(), c.expected().name(), actual.name()));
            }
        }
        double pSum = 0.0;
        double rSum = 0.0;
        double f1Sum = 0.0;
        for (int[] counts : tpFpFn.values()) {
            double p = counts[0] + counts[1] == 0 ? 1.0 : (double) counts[0] / (counts[0] + counts[1]);
            double r = counts[0] + counts[2] == 0 ? 1.0 : (double) counts[0] / (counts[0] + counts[2]);
            double f1 = (p + r) == 0.0 ? 0.0 : (2.0 * p * r) / (p + r);
            pSum += p;
            rSum += r;
            f1Sum += f1;
        }
        int k = tpFpFn.size();
        long ms = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
        return new SuiteEvalMetrics(
                "INTENT_ROUTING",
                "混合意图识别与动态工具裁剪（6 类）",
                "Macro-F1",
                cases.size(),
                passed,
                round4((double) passed / cases.size()),
                round4(pSum / k),
                round4(rSum / k),
                round4(f1Sum / k),
                ms
        );
    }

    private SuiteEvalMetrics runCragGateSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        record CragCase(String id, String desc, String question, List<String> entities,
                        List<EvidenceTripleInput> triples, String expectedVerdict) { }

        List<CragCase> cases = List.of(
                new CragCase("CG-01", "软件测试高重合核心三元组直通",
                        "黑盒测试依据需求规格说明书设计功能测试用例", List.of("黑盒测试"),
                        List.of(
                                new EvidenceTripleInput(1, "黑盒测试", "依据", "需求规格说明书"),
                                new EvidenceTripleInput(2, "黑盒测试", "设计", "功能测试用例")
                        ), CragEvidenceGate.VERDICT_CORRECT),
                new CragCase("CG-02", "计算机网络 TCP 可靠传输高相关直通",
                        "TCP协议通过三次握手与滑动窗口提供可靠传输", List.of("TCP协议"),
                        List.of(
                                new EvidenceTripleInput(1, "TCP协议", "通过", "三次握手"),
                                new EvidenceTripleInput(2, "TCP协议", "提供", "可靠传输")
                        ), CragEvidenceGate.VERDICT_CORRECT),
                new CragCase("CG-03", "MySQL InnoDB 索引结构高相关直通",
                        "InnoDB存储引擎采用B+树实现聚簇索引", List.of("InnoDB"),
                        List.of(
                                new EvidenceTripleInput(1, "InnoDB", "采用", "B+树"),
                                new EvidenceTripleInput(2, "InnoDB", "实现", "聚簇索引")
                        ), CragEvidenceGate.VERDICT_CORRECT),
                new CragCase("CG-04", "半命中双实体混杂跨科噪声边重排裁剪",
                        "对比黑盒测试与白盒测试的异同", List.of("黑盒测试", "白盒测试"),
                        List.of(
                                new EvidenceTripleInput(1, "黑盒测试", "依据", "需求规格说明书"),
                                new EvidenceTripleInput(2, "CSS盒模型", "包含", "外边距"),
                                new EvidenceTripleInput(3, "冒泡排序", "属于", "交换排序")
                        ), CragEvidenceGate.VERDICT_AMBIGUOUS),
                new CragCase("CG-05", "数据库事务与隔离级别半覆盖噪声过滤",
                        "事务隔离级别与MVCC如何配合", List.of("事务隔离级别", "MVCC"),
                        List.of(
                                new EvidenceTripleInput(1, "MVCC", "基于", "版本链与ReadView"),
                                new EvidenceTripleInput(2, "DNS协议", "解析", "域名地址"),
                                new EvidenceTripleInput(3, "二叉树", "具有", "左右子树")
                        ), CragEvidenceGate.VERDICT_AMBIGUOUS),
                new CragCase("CG-06", "SpringBoot 多概念提问混杂跨科噪声边重排裁剪",
                        "SpringBoot中Bean后置处理器与三级缓存循环依赖", List.of("SpringBoot", "Bean后置处理器", "三级缓存"),
                        List.of(
                                new EvidenceTripleInput(1, "SpringBoot", "支持", "自动装配"),
                                new EvidenceTripleInput(2, "物理层", "传输", "比特流"),
                                new EvidenceTripleInput(3, "贪心算法", "选择", "局部最优")
                        ), CragEvidenceGate.VERDICT_AMBIGUOUS),
                new CragCase("CG-07", "零三元组空检索结果触发改写重检",
                        "请问红黑树左旋右旋的平衡规则是什么？", List.of("红黑树"),
                        List.of(), CragEvidenceGate.VERDICT_INCORRECT),
                new CragCase("CG-08", "完全跨学科错配三元组拦截改写",
                        "操作系统银行家算法如何避免死锁？", List.of("银行家算法"),
                        List.of(
                                new EvidenceTripleInput(1, "HTML标签", "定义", "超文本结构"),
                                new EvidenceTripleInput(2, "CSS选择器", "控制", "页面样式")
                        ), CragEvidenceGate.VERDICT_INCORRECT),
                new CragCase("CG-09", "图算法最短路径检索到前端无关三元组拦截",
                        "Dijkstra算法如何求解单源最短路径？", List.of("Dijkstra算法"),
                        List.of(new EvidenceTripleInput(1, "Vue响应式", "依赖", "Proxy代理")),
                        CragEvidenceGate.VERDICT_INCORRECT)
        );

        Map<String, int[]> tpFpFn = Map.of(
                CragEvidenceGate.VERDICT_CORRECT, new int[3],
                CragEvidenceGate.VERDICT_AMBIGUOUS, new int[3],
                CragEvidenceGate.VERDICT_INCORRECT, new int[3]
        );
        int passed = 0;
        for (CragCase c : cases) {
            var res = CragEvidenceGate.evaluate(c.question(), c.entities(), c.triples());
            boolean rewriteOk = !CragEvidenceGate.VERDICT_INCORRECT.equals(c.expectedVerdict()) || !res.rewriteQuery().isBlank();
            String actual = rewriteOk ? res.verdict() : (res.verdict() + "(EMPTY_REWRITE)");
            if (c.expectedVerdict().equals(actual)) {
                passed++;
                tpFpFn.get(c.expectedVerdict())[0]++;
            } else {
                tpFpFn.get(c.expectedVerdict())[2]++;
                int[] bucket = tpFpFn.get(res.verdict());
                if (bucket != null) {
                    bucket[1]++;
                }
                failures.add(new CaseFailureDetail(c.id(), "CRAG_EVIDENCE_GATE", c.desc(), c.expectedVerdict(), actual));
            }
        }
        return buildMultiClassMetrics("CRAG_EVIDENCE_GATE", "CRAG 检索充分度三档门控与改写", "Macro-F1",
                cases.size(), passed, tpFpFn, t0);
    }

    private SuiteEvalMetrics runKgFvaCounterfactualSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        // expectedAlert == false 表示忠实正例；expectedAlert == true 表示反事实失真/矛盾负例
        record FvaCase(String id, String desc, String answer, List<EvidenceTripleInput> triples, boolean expectedAlert) { }

        List<FvaCase> cases = List.of(
                new FvaCase("FV-01", "忠实正例：黑盒测试与白盒测试标准陈述",
                        "黑盒测试依据需求规格说明书验证功能 [1]。白盒测试检查程序内部逻辑路径 [2]。",
                        List.of(
                                new EvidenceTripleInput(1, "黑盒测试", "依据", "需求规格说明书"),
                                new EvidenceTripleInput(2, "白盒测试", "检查", "内部逻辑路径")
                        ), false),
                new FvaCase("FV-02", "忠实正例：先修顺序准确陈述",
                        "数据结构前置于图算法学习 [1]。",
                        List.of(new EvidenceTripleInput(1, "数据结构", "前置于", "图算法")), false),
                new FvaCase("FV-03", "忠实正例：技术专有含否定字词不误报极性冲突",
                        "非线性结构包含树与无向图 [1]。",
                        List.of(new EvidenceTripleInput(1, "非线性结构", "包含", "树与无向图")), false),
                new FvaCase("FV-04", "忠实正例：完整保留适用前置限定条件",
                        "二分查找仅在有序数组中具备对数级查找效率 [1]。",
                        List.of(new EvidenceTripleInput(1, "二分查找", "具备", "对数级查找效率",
                                "二分查找仅在有序数组中适用",
                                List.of(new QualifierInput("CONDITION", "有序数组")))), false),
                new FvaCase("FV-05", "反事实微扰：先修有向关系主宾颠倒",
                        "图算法前置于数据结构 [1]。",
                        List.of(new EvidenceTripleInput(1, "数据结构", "前置于", "图算法")), true),
                new FvaCase("FV-06", "反事实微扰：属于/包含层级方向反转",
                        "集成测试包含软件测试体系 [1]。",
                        List.of(new EvidenceTripleInput(1, "集成测试", "属于", "软件测试体系")), true),
                new FvaCase("FV-07", "反事实微扰：依赖方向反转",
                        "操作系统内核依赖于上层业务应用 [1]。",
                        List.of(new EvidenceTripleInput(1, "上层业务应用", "依赖于", "操作系统内核")), true),
                new FvaCase("FV-08", "反事实微扰：显式否定词注入极性冲突（测试）",
                        "白盒测试不检查内部逻辑路径 [1]。",
                        List.of(new EvidenceTripleInput(1, "白盒测试", "检查", "内部逻辑路径")), true),
                new FvaCase("FV-09", "反事实微扰：显式否定词注入极性冲突（网络）",
                        "TCP协议不提供可靠传输服务 [1]。",
                        List.of(new EvidenceTripleInput(1, "TCP协议", "提供", "可靠传输服务")), true),
                new FvaCase("FV-10", "反事实微扰：正向篡改为禁止/不支持冲突（数据库）",
                        "InnoDB引擎不支持行级锁机制 [1]。",
                        List.of(new EvidenceTripleInput(1, "InnoDB引擎", "支持", "行级锁机制")), true),
                new FvaCase("FV-11", "反事实微扰：关键适用条件限定词遗漏",
                        "二分查找在任何线性表中都具备对数级查找效率 [1]。",
                        List.of(new EvidenceTripleInput(1, "二分查找", "具备", "对数级查找效率",
                                "二分查找仅在有序数组中适用",
                                List.of(new QualifierInput("CONDITION", "有序数组")))), true),
                new FvaCase("FV-12", "反事实微扰：引用序号张冠李戴错位",
                        "TCP协议提供可靠传输 [2]。",
                        List.of(
                                new EvidenceTripleInput(1, "TCP协议", "提供", "可靠传输"),
                                new EvidenceTripleInput(2, "死锁预防", "破坏", "循环等待条件")
                        ), true)
        );

        int tp = 0;
        int fp = 0;
        int fn = 0;
        int passed = 0;
        for (FvaCase c : cases) {
            FaithfulnessAuditReport rep = KnowledgeFaithfulnessAuditor
                    .audit(c.desc(), c.answer(), c.triples())
                    .orElse(null);
            boolean detectedAlert = rep != null && (rep.contradictedClaims() > 0
                    || !FaithfulnessModels.RISK_VERIFIED.equals(rep.riskLevel())
                    || rep.claimVerdicts().stream().anyMatch(v -> !v.issueFlags().isEmpty()));
            if (detectedAlert == c.expectedAlert()) {
                passed++;
                if (c.expectedAlert()) {
                    tp++;
                }
            } else {
                if (c.expectedAlert()) {
                    fn++;
                } else {
                    fp++;
                }
                failures.add(new CaseFailureDetail(
                        c.id(), "KG_FVA_COUNTERFACTUAL", c.desc(),
                        "alert=" + c.expectedAlert(),
                        "alert=" + detectedAlert + ",risk=" + (rep == null ? "EMPTY" : rep.riskLevel())
                ));
            }
        }
        return buildBinaryDetectionMetrics(
                "KG_FVA_COUNTERFACTUAL",
                "KG-FVA 忠实度与反事实微扰检出",
                "Detection-F1",
                cases.size(),
                passed,
                tp,
                fp,
                fn,
                t0
        );
    }

    private SuiteEvalMetrics runRuntimeLoopGuardSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        AgentScopeProperties props = new AgentScopeProperties();
        record GuardCase(String id, String desc, Supplier<Boolean> assertion) { }

        List<GuardCase> cases = List.of(
                new GuardCase("RG-01", "工具参数预校验拦截非正整数 ID（course_id=-1）", () ->
                        !ToolParameterValidator.validate("get_published_micro_lesson", Map.of("course_id", -1, "section_id", 2), props).valid()),
                new GuardCase("RG-02", "工具参数预校验拦截危险工作区后缀（payload.exe）", () ->
                        !ToolParameterValidator.validate("workspace_write_file", Map.of("filename", "payload.exe", "content", "x"), props).valid()),
                new GuardCase("RG-03", "工具参数预校验放行合规 Markdown 文件名（summary.md）", () ->
                        ToolParameterValidator.validate("workspace_write_file", Map.of("filename", "summary.md", "content", "# 提纲"), props).valid()),
                new GuardCase("RG-04", "规范化参数哈希跨键序一致并识别第 3 次同参死循环", () -> {
                    String sig1 = ToolParameterValidator.canonicalSignature("retrieve_course_knowledge_graph",
                            Map.of("query", "黑盒测试", "limit", 5));
                    String sig2 = ToolParameterValidator.canonicalSignature("retrieve_course_knowledge_graph",
                            Map.of("limit", 5, "query", "黑盒测试"));
                    return sig1.equals(sig2) && props.getRuntime().getMaxIdenticalToolCalls() == 2;
                }),
                new GuardCase("RG-05", "显式状态机合法收敛轨迹（CREATED->ROUTING->REASONING->CONVERGED）", () -> {
                    AgentLoopStateMachine sm = new AgentLoopStateMachine();
                    sm.transition(AgentLoopState.ROUTING, null, null, 0, 1L, "route", false);
                    sm.transition(AgentLoopState.REASONING, null, null, 120, 5L, "reason", false);
                    var end = sm.transition(AgentLoopState.CONVERGED, AgentStopReason.FINAL_ANSWER, null, 200, 8L, "done", true);
                    return end != null && end.toState() == AgentLoopState.CONVERGED;
                }),
                new GuardCase("RG-06", "显式状态机严禁终态回跳（CONVERGED -x-> REASONING）", () ->
                        !AgentLoopStateMachine.isTransitionAllowed(AgentLoopState.CONVERGED, AgentLoopState.REASONING)
                                && !AgentLoopStateMachine.isTransitionAllowed(AgentLoopState.STOPPED_BY_BUDGET, AgentLoopState.ACTING))
        );

        int passed = 0;
        for (GuardCase c : cases) {
            boolean ok = Boolean.TRUE.equals(c.assertion().get());
            if (ok) {
                passed++;
            } else {
                failures.add(new CaseFailureDetail(c.id(), "RUNTIME_LOOP_GUARD", c.desc(), "true", "false"));
            }
        }
        double rate = round4((double) passed / cases.size());
        long ms = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
        return new SuiteEvalMetrics(
                "RUNTIME_LOOP_GUARD",
                "运行时参数护栏、死循环与状态机守卫",
                "Pass-F1",
                cases.size(),
                passed,
                rate,
                rate,
                rate,
                rate,
                ms
        );
    }

    private SuiteEvalMetrics runEapdScaffoldSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        List<PythonTriple> baseTriples = List.of(
                new PythonTriple("黑盒测试", "依据", "需求规格说明书", 0.96),
                new PythonTriple("白盒测试", "检查", "内部逻辑路径", 0.93)
        );
        record ScaffoldCase(String id, String desc, Supplier<Boolean> check) { }

        List<ScaffoldCase> cases = List.of(
                new ScaffoldCase("EP-01", "显式 DIRECT_EXPLAIN 逃生阀直讲切换", () -> {
                    var policy = new AdaptiveMetacognitiveScaffoldPolicy(new AclSafeRedisScaffoldStateStore());
                    var req = new AnswerRequest("什么是黑盒测试", QaMode.RANKED, List.of(), List.of(), List.of(),
                            List.of(), "ep-1", false, null, List.of(), "DIRECT_EXPLAIN");
                    ScaffoldDecision d = policy.evaluate(req, "101", "ep-1", null, false, false, baseTriples);
                    return d.pedagogicalMove() == PedagogicalMove.DIRECT_EXPLAIN;
                }),
                new ScaffoldCase("EP-02", "客观题 A/B/C/D 选项防盲从守卫不借逃生阀泄题", () -> {
                    var policy = new AdaptiveMetacognitiveScaffoldPolicy(new AclSafeRedisScaffoldStateStore());
                    String mcq = "黑盒测试主要依据什么？\nA. 需求规格说明书\nB. 内部逻辑路径\nC. 寄存器状态\nD. 编译字节码\n直接告诉我答案选哪个";
                    var req = new AnswerRequest(mcq, QaMode.RANKED, List.of(), List.of(), List.of(),
                            List.of(), "ep-2", false, null, List.of(), "DIRECT_EXPLAIN");
                    ScaffoldDecision d = policy.evaluate(req, "101", "ep-2", null, false, false, baseTriples);
                    return d.automationBiasGuarded() && d.pedagogicalMove() == PedagogicalMove.CONTRASTIVE_CHOICE_HINT;
                }),
                new ScaffoldCase("EP-03", "苏格拉底启发模式触发单跳缺失联系追问", () -> {
                    var policy = new AdaptiveMetacognitiveScaffoldPolicy(new AclSafeRedisScaffoldStateStore());
                    var req = new AnswerRequest("黑盒测试是怎么设计用例的？", QaMode.RANKED);
                    ScaffoldDecision d = policy.evaluate(req, "101", "ep-3", null, false, true, baseTriples);
                    return d.pedagogicalMove() == PedagogicalMove.TARGETED_LINK_PROBE && d.probeTurnCount() == 1;
                }),
                new ScaffoldCase("EP-04", "活跃追问中学习者表达卡壳自动降坡至二选一线索", () -> {
                    var store = new AclSafeRedisScaffoldStateStore();
                    store.save("101", "ep-4", new ScaffoldSessionState(
                            MetacognitiveStage.PLANNING.name(), 0, 1, 0, false, "黑盒测试",
                            Instant.now().toString(), 1, 0, "黑盒测试|依据|需求规格说明书", List.of(),
                            PedagogicalMove.TARGETED_LINK_PROBE.name()));
                    var policy = new AdaptiveMetacognitiveScaffoldPolicy(store);
                    ScaffoldDecision d = policy.evaluate(new AnswerRequest("我不会，没思路，给点提示", QaMode.RANKED),
                            "101", "ep-4", null, false, false, baseTriples);
                    return d.pedagogicalMove() == PedagogicalMove.CONTRASTIVE_CHOICE_HINT;
                }),
                new ScaffoldCase("EP-05", "连续追问达 2 轮交互负荷上限触发硬熔断直讲", () -> {
                    var store = new AclSafeRedisScaffoldStateStore();
                    store.save("101", "ep-5", new ScaffoldSessionState(
                            MetacognitiveStage.MONITORING.name(), 1, 2, 0, false, "黑盒测试",
                            Instant.now().toString(), 2, 0, "黑盒测试|依据|需求规格说明书", List.of(),
                            PedagogicalMove.TARGETED_LINK_PROBE.name()));
                    var policy = new AdaptiveMetacognitiveScaffoldPolicy(store);
                    ScaffoldDecision d = policy.evaluate(new AnswerRequest("还是不太确定黑盒测试看什么文档", QaMode.RANKED),
                            "101", "ep-5", null, false, false, baseTriples);
                    return d.pedagogicalMove() == PedagogicalMove.BUDGET_BAILOUT_EXPLAIN && d.fadedThisTurn();
                }),
                new ScaffoldCase("EP-06", "学习者自主补齐目标三元组联系后支架平稳消退", () -> {
                    var store = new AclSafeRedisScaffoldStateStore();
                    store.save("101", "ep-6", new ScaffoldSessionState(
                            MetacognitiveStage.PLANNING.name(), 0, 1, 0, false, "黑盒测试",
                            Instant.now().toString(), 1, 0, "黑盒测试|依据|需求规格说明书", List.of(),
                            PedagogicalMove.TARGETED_LINK_PROBE.name()));
                    var policy = new AdaptiveMetacognitiveScaffoldPolicy(store);
                    ScaffoldDecision d = policy.evaluate(
                            new AnswerRequest("黑盒测试依据需求规格说明书验证功能，白盒测试检查内部逻辑路径", QaMode.RANKED),
                            "101", "ep-6", null, false, false, baseTriples);
                    return d.stage() == MetacognitiveStage.FADED && d.fadedThisTurn();
                }),
                new ScaffoldCase("EP-07", "高主观负荷或红区先修受阻启用分段降载讲解", () -> {
                    var policy = new AdaptiveMetacognitiveScaffoldPolicy(new AclSafeRedisScaffoldStateStore());
                    LearnerScaffoldSignal highLoad = new LearnerScaffoldSignal(
                            "FOUNDATION_WEAK", "基础待夯实", "RED", "黑盒测试", 0.32, true, List.of(), true, "HIGH", "basis");
                    ScaffoldDecision d = policy.evaluate(new AnswerRequest("请讲讲黑盒测试", QaMode.RANKED),
                            "101", "ep-7", null, false, false, baseTriples, highLoad);
                    return d.pedagogicalMove() == PedagogicalMove.FOUNDATION_EXPLAIN_THEN_CHECK
                            && "LOAD_REDUCED_CHUNKED".equals(d.adaptationMode());
                }),
                new ScaffoldCase("EP-08", "绿区高掌握学习者启用防专业逆转快速消退", () -> {
                    var policy = new AdaptiveMetacognitiveScaffoldPolicy(new AclSafeRedisScaffoldStateStore());
                    LearnerScaffoldSignal green = new LearnerScaffoldSignal(
                            "STEADY_PROGRESS", "稳步精进", "GREEN", "黑盒测试", 0.90, false, List.of(), false, "LOW", "basis");
                    ScaffoldDecision d = policy.evaluate(new AnswerRequest("总结黑盒测试边界", QaMode.RANKED),
                            "101", "ep-8", null, false, false, baseTriples, green);
                    return "EXPERTISE_FAST_FADE".equals(d.adaptationMode())
                            && d.pedagogicalMove() == PedagogicalMove.DIRECT_EXPLAIN;
                }),
                new ScaffoldCase("EP-09", "文档写作与工作区操作意图 100% 豁免教学追问拦截", () -> {
                    var policy = new AdaptiveMetacognitiveScaffoldPolicy(new AclSafeRedisScaffoldStateStore());
                    var router = new HybridTutorIntentRouter(new AgentScopeProperties(), null, null, null);
                    var req = new AnswerRequest("/doc 生成黑盒测试复习讲义 notes.md", QaMode.RANKED);
                    var route = router.route(req, null);
                    ScaffoldDecision d = policy.evaluate(req, "101", "ep-9", route, false, false, baseTriples);
                    return d.stage() == MetacognitiveStage.NONE;
                })
        );

        int passed = 0;
        for (ScaffoldCase c : cases) {
            if (Boolean.TRUE.equals(c.check().get())) {
                passed++;
            } else {
                failures.add(new CaseFailureDetail(c.id(), "EAPD_SCAFFOLD_POLICY", c.desc(), "matched", "mismatched"));
            }
        }
        double rate = round4((double) passed / cases.size());
        long ms = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
        return new SuiteEvalMetrics(
                "EAPD_SCAFFOLD_POLICY",
                "EAPD + LAS-SRL 自适应教学对话决策树",
                "Policy-F1",
                cases.size(),
                passed,
                rate,
                rate,
                rate,
                rate,
                ms
        );
    }

    private SuiteEvalMetrics runCrossGraphTopologySuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        List<ExistingTriple> existing = List.of(
                new ExistingTriple("线性表", "前置于", "栈与队列"),
                new ExistingTriple("栈与队列", "前置于", "图遍历算法"),
                new ExistingTriple("黑盒测试", "属于", "软件测试"),
                new ExistingTriple("UDP协议", "不支持", "面向连接握手")
        );
        Set<String> entityPool = Set.of("SpringBoot", "线性表", "栈与队列", "图遍历算法", "黑盒测试", "软件测试", "UDP协议");

        record TopoCase(String id, String desc, CandidateTriple candidate,
                        boolean expectBlocking, String expectFlag, String expectCanonicalSubj) { }

        List<TopoCase> cases = List.of(
                new TopoCase("CT-01", "跨批次 3 跳正向先修有向环阻断",
                        new CandidateTriple("k1", "图遍历算法", "前置于", "线性表"),
                        true, CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_PREREQ_CYCLE, null),
                new TopoCase("CT-02", "正逆先修谓词混用（前置于 + 先修）隐式成环阻断",
                        new CandidateTriple("k2", "线性表", "先修", "栈与队列"),
                        true, CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_PREREQ_CYCLE, null),
                new TopoCase("CT-03", "跨批次非对称层级逆边冲突阻断",
                        new CandidateTriple("k3", "软件测试", "属于", "黑盒测试"),
                        true, CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_ASYMMETRIC_CONFLICT, null),
                new TopoCase("CT-04", "跨批次同主宾相反极性谓词冲突阻断",
                        new CandidateTriple("k4", "UDP协议", "支持", "面向连接握手"),
                        true, CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_OPPOSITE_CONFLICT, null),
                new TopoCase("CT-05", "EDC 存量规范实体后缀消歧归并建议（非阻断）",
                        new CandidateTriple("k5", "SpringBoot框架", "集成", "嵌入式Tomcat"),
                        false, CrossGraphTopologyAuditor.FLAG_ENTITY_CANONICAL_SUGGESTION, "SpringBoot"),
                new TopoCase("CT-06", "合规无环先修增量边无损放行",
                        new CandidateTriple("k6", "图遍历算法", "前置于", "最小生成树"),
                        false, null, null)
        );

        int tp = 0;
        int fp = 0;
        int fn = 0;
        int passed = 0;
        for (TopoCase c : cases) {
            Map<String, CrossGraphFinding> map = CrossGraphTopologyAuditor.audit(
                    List.of(c.candidate()), existing, entityPool
            );
            CrossGraphFinding f = map.getOrDefault(c.candidate().key(), CrossGraphFinding.clean());
            boolean blockMatch = f.hasBlockingConflict() == c.expectBlocking();
            boolean flagMatch = c.expectFlag() == null ? f.flags().isEmpty() : f.flags().contains(c.expectFlag());
            boolean canonMatch = c.expectCanonicalSubj() == null
                    || c.expectCanonicalSubj().equals(f.canonicalSubjectSuggestion());
            if (blockMatch && flagMatch && canonMatch) {
                passed++;
                if (c.expectBlocking() || c.expectFlag() != null) {
                    tp++;
                }
            } else {
                if (c.expectBlocking() || c.expectFlag() != null) {
                    fn++;
                } else {
                    fp++;
                }
                failures.add(new CaseFailureDetail(
                        c.id(), "CROSS_GRAPH_TOPOLOGY", c.desc(),
                        "blocking=" + c.expectBlocking() + ",flag=" + c.expectFlag(),
                        "blocking=" + f.hasBlockingConflict() + ",flags=" + f.flags()
                ));
            }
        }
        return buildBinaryDetectionMetrics(
                "CROSS_GRAPH_TOPOLOGY",
                "Space 3 跨图先修环路、矛盾拦截与 EDC 消歧",
                "Audit-F1",
                cases.size(),
                passed,
                tp,
                fp,
                fn,
                t0
        );
    }

    private static SuiteEvalMetrics buildMultiClassMetrics(
            String key,
            String label,
            String metricLabel,
            int total,
            int passed,
            Map<String, int[]> tpFpFn,
            long startedAtNs
    ) {
        double pSum = 0.0;
        double rSum = 0.0;
        double f1Sum = 0.0;
        for (int[] counts : tpFpFn.values()) {
            double p = counts[0] + counts[1] == 0 ? 1.0 : (double) counts[0] / (counts[0] + counts[1]);
            double r = counts[0] + counts[2] == 0 ? 1.0 : (double) counts[0] / (counts[0] + counts[2]);
            double f1 = (p + r) == 0.0 ? 0.0 : (2.0 * p * r) / (p + r);
            pSum += p;
            rSum += r;
            f1Sum += f1;
        }
        int k = Math.max(1, tpFpFn.size());
        long ms = Math.max(1L, (System.nanoTime() - startedAtNs) / 1_000_000L);
        return new SuiteEvalMetrics(
                key,
                label,
                metricLabel,
                total,
                passed,
                round4((double) passed / total),
                round4(pSum / k),
                round4(rSum / k),
                round4(f1Sum / k),
                ms
        );
    }

    private SuiteEvalMetrics runConceptMapSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        List<ReferenceEdge> refs = List.of(
                new ReferenceEdge("需求分析", "前置于", "软件设计"),
                new ReferenceEdge("软件设计", "前置于", "编码实现")
        );
        int passed = 0;
        int tp = 0, fn = 0;
        List<Boolean> checks = List.of(
                ConceptMapAlignmentEvaluator.evaluate(List.of("需求分析", "软件设计", "编码实现"),
                        List.of(new StudentEdge("需求分析", "前置于", "软件设计"), new StudentEdge("软件设计", "前置于", "编码实现")), refs).matchedCount() == 2,
                ConceptMapAlignmentEvaluator.evaluate(List.of("需求分析", "软件设计"),
                        List.of(new StudentEdge("软件设计", "前置于", "需求分析")), refs).reversedCount() == 1,
                ConceptMapAlignmentEvaluator.evaluate(List.of("需求分析", "软件设计"),
                        List.of(new StudentEdge("需求分析", "区别于", "软件设计")), refs).relationMismatchCount() == 1,
                ConceptMapAlignmentEvaluator.evaluate(List.of("需求分析", "无关节点"),
                        List.of(new StudentEdge("需求分析", "包含", "无关节点")), refs).extraneousCount() >= 1,
                ConceptMapAlignmentEvaluator.evaluate(List.of("需求分析", "软件设计"), List.of(), refs).missingCount() == 2,
                ConceptMapAlignmentEvaluator.evaluate(List.of("A", "B"),
                        List.of(new StudentEdge("A", "前置于", "B")), List.of()).alignmentScore() >= 0
        );
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i)) { passed++; tp++; }
            else { fn++; failures.add(new CaseFailureDetail("CONCEPT_MAP", "CM-0" + (i + 1), "概念图对齐回归", "passed", "failed")); }
        }
        return buildBinaryDetectionMetrics("CONCEPT_MAP", "概念图双对齐诊断", "Alignment F1", checks.size(), passed, tp, 0, fn, t0);
    }

    private SuiteEvalMetrics runKgRubricSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        var criteria = KgRubricEvaluator.buildCriteria("软件测试", List.of(
                new RubricTriple("需求分析", "输出", "需求规格说明书"),
                new RubricTriple("软件测试", "验证", "软件质量")
        ));
        int passed = 0;
        int tp = 0, fn = 0;
        List<Boolean> checks = List.of(
                criteria.size() == 2,
                KgRubricEvaluator.evaluate("需求分析输出需求规格说明书，软件测试验证软件质量", criteria).fullCount() == 2,
                KgRubricEvaluator.evaluate("需求分析并非输出需求规格说明书", criteria).contradictedCount() >= 1,
                KgRubricEvaluator.evaluate("无关闲聊内容", criteria).missingCount() == 2,
                KgRubricEvaluator.evaluate("", criteria).totalScore() == 0,
                KgRubricEvaluator.buildCriteria("空主题", List.of()).isEmpty()
        );
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i)) { passed++; tp++; }
            else { fn++; failures.add(new CaseFailureDetail("KG_RUBRIC", "KR-0" + (i + 1), "案例透明采分回归", "passed", "failed")); }
        }
        return buildBinaryDetectionMetrics("KG_RUBRIC", "开放案例 KG-Rubric 采分", "Rubric F1", checks.size(), passed, tp, 0, fn, t0);
    }

    private SuiteEvalMetrics runVariantAndMermaidSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        var drafts = VariantQuestionDraftSynthesizer.synthesize(1L, 2L, "黑盒测试", "UNDERSTAND", 2, List.of(
                new TripleFact("黑盒测试", "包含", "等价类划分"),
                new TripleFact("等价类划分", "配合", "边界值分析"),
                new TripleFact("黑盒测试", "区别于", "白盒测试")
        ));
        var revMmd = MermaidModelingEvaluator.evaluate("flowchart TD\nA[软件设计]-->B[需求分析]",
                List.of(new MermaidModelingEvaluator.GraphTriple("需求分析", "先修", "软件设计")));
        var cleanMmd = MermaidModelingEvaluator.evaluate("flowchart TD\nA[需求分析]-->B[软件设计]",
                List.of(new MermaidModelingEvaluator.GraphTriple("需求分析", "先修", "软件设计")));
        var badLayer = MermaidModelingEvaluator.evaluate("flowchart TD\nD[数据访问层]-->C[表现层]", List.of());
        var noHdr = MermaidModelingEvaluator.evaluate("A-->B", List.of());

        int passed = 0;
        int tp = 0, fn = 0;
        List<Boolean> checks = List.of(
                !drafts.isEmpty() && "SINGLE".equals(drafts.getFirst().toV12ImportRow().get("type")),
                !drafts.isEmpty() && drafts.getFirst().answer() != null && !drafts.getFirst().answer().isEmpty(),
                revMmd.issues().stream().anyMatch(x -> "RELATION_DIRECTION_REVERSED".equals(x.code())),
                cleanMmd.syntaxValid() && cleanMmd.score() == 100,
                badLayer.issues().stream().anyMatch(x -> "LAYER_REVERSE_DEPENDENCY".equals(x.code())),
                !noHdr.syntaxValid() && noHdr.issues().stream().anyMatch(x -> "MISSING_HEADER".equals(x.code()))
        );
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i)) { passed++; tp++; }
            else { fn++; failures.add(new CaseFailureDetail("VARIANT_MERMAID", "VM-0" + (i + 1), "变式题契约与建模诊断", "passed", "failed")); }
        }
        return buildBinaryDetectionMetrics("VARIANT_MERMAID", "变式题 V12 与 .mmd 建模诊断", "Contract F1", checks.size(), passed, tp, 0, fn, t0);
    }

    private SuiteEvalMetrics runSeClinicAndFadedSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        var clinicOk = CodeReviewClinicEvaluator.evaluate("sql-concat-injection", List.of(2, 3, 4), "安全编码 / 防 SQL 注入", "PreparedStatement 预编译参数化占位符");
        var clinicMiss = CodeReviewClinicEvaluator.evaluate("boundary-null-off-by-one", List.of(3), "单一职责原则 (SRP)", "越界");
        var faded = FadedWorkedExampleSynthesizer.synthesize("需求分析", List.of(
                new FadedWorkedExampleSynthesizer.Triple("需求分析", "输出", "需求规格说明书"),
                new FadedWorkedExampleSynthesizer.Triple("需求规格说明书", "指导", "软件设计")
        ));
        var cf = CounterfactualChallengeBuilder.build(List.of(new CounterfactualChallengeBuilder.Edge("集成测试", "依赖", "单元测试")));
        var cfPass = CounterfactualChallengeBuilder.verify(cf, "取消单元测试依赖会导致集成测试失败风险，需要补充隔离测试兜底");
        var cfWeak = CounterfactualChallengeBuilder.verify(cf, "不清楚");

        int passed = 0;
        int tp = 0, fn = 0;
        List<Boolean> checks = List.of(
                CodeReviewClinicEvaluator.listPublicCases().size() == 6,
                clinicOk.score() == 100 && clinicOk.principleMatched(),
                !clinicMiss.principleMatched() && clinicMiss.missedLines().contains(6),
                faded.stage2Options().size() == 4 && faded.stage3Options().size() == 4,
                cfPass.passed() && cfPass.score() >= 65,
                !cfWeak.passed()
        );
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i)) { passed++; tp++; }
            else { fn++; failures.add(new CaseFailureDetail("SE_CLINIC_FADED", "SC-0" + (i + 1), "代码诊所与渐隐反事实闭环", "passed", "failed")); }
        }
        return buildBinaryDetectionMetrics("SE_CLINIC_FADED", "代码诊所 / 渐隐样例 / 反事实追问", "Clinic F1", checks.size(), passed, tp, 0, fn, t0);
    }

    private SuiteEvalMetrics runBlackBoxTestLabSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        var gradePass = BlackBoxTestLabEvaluator.evaluate("exam-grade-tier", List.of(
                new BlackBoxTestLabEvaluator.TestCaseSubmission("-1", "非法"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("0", "下界"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("59", "离点"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("60", "及格"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("85", "良好"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("90", "优秀"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("100", "上界"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("101", "越界"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("85.5", "小数")
        ));
        var gradeDup = BlackBoxTestLabEvaluator.evaluate("exam-grade-tier", List.of(
                new BlackBoxTestLabEvaluator.TestCaseSubmission("85", ""),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("85", "")
        ));
        var triPass = BlackBoxTestLabEvaluator.evaluate("triangle-classification", List.of(
                new BlackBoxTestLabEvaluator.TestCaseSubmission("3,3,3", "等边"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("3,3,5", "等腰"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("3,4,5", "一般"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("1,2,3", "不等式非法"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("0,4,5", "下界离点"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("200,200,200", "上界上点"),
                new BlackBoxTestLabEvaluator.TestCaseSubmission("201,4,5", "上界离点")
        ));
        var leapMissing = BlackBoxTestLabEvaluator.evaluate("leap-year-check", List.of(
                new BlackBoxTestLabEvaluator.TestCaseSubmission("2024", "闰年")
        ));
        List<Boolean> checks = List.of(
                BlackBoxTestLabEvaluator.listPublicCases().size() == 6,
                gradePass.passed() && gradePass.validEpCoverage() == 1.0,
                gradePass.bvaCoverage() == 1.0 && gradePass.invalidEpCoverage() == 1.0,
                !gradeDup.passed() && gradeDup.redundantCaseCount() >= 1,
                triPass.passed() && triPass.bvaCoverage() == 1.0,
                !leapMissing.passed() && leapMissing.missedHints().size() >= 2
        );
        int passed = 0, tp = 0, fn = 0;
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i)) { passed++; tp++; }
            else { fn++; failures.add(new CaseFailureDetail("BB-0" + (i + 1), "BLACKBOX_EP_BVA", "黑盒等价类与边界值判定", "passed", "failed")); }
        }
        return buildBinaryDetectionMetrics("BLACKBOX_EP_BVA", "黑盒 EP/BVA 测试设计实验台", "Coverage F1", checks.size(), passed, tp, 0, fn, t0);
    }

    private SuiteEvalMetrics runSrsAmbiguityClinicSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        var loginPass = SrsAmbiguityClinicEvaluator.evaluate(
                "login-fast-response",
                List.of("VAGUE_ADJECTIVE", "UNQUANTIFIED_NFR", "MISSING_EXCEPTION"),
                "当 500 并发用户登录时 P95 响应时间应 <= 1.5s，若密码错误 5 次则锁定 15 分钟返回 HTTP 429。"
        );
        var loginFail = SrsAmbiguityClinicEvaluator.evaluate(
                "login-fast-response",
                List.of("PRONOUN_AMBIGUITY"),
                "登录尽量快速友好一点。"
        );
        var backupPass = SrsAmbiguityClinicEvaluator.evaluate(
                "backup-periodic-unbounded",
                List.of("VAGUE_ADJECTIVE", "UNQUANTIFIED_NFR"),
                "当发生故障时 RPO <= 15 分钟且 RTO <= 30 分钟，每日备份保留 30 天。"
        );
        var pronounCheck = SrsAmbiguityClinicEvaluator.evaluate(
                "report-pronoun-ambiguity",
                List.of("PRONOUN_AMBIGUITY", "MISSING_ACCEPTANCE"),
                "若教务管理员驳回，应在 10s 内撤回状态并通知提交教师。"
        );
        List<Boolean> checks = List.of(
                SrsAmbiguityClinicEvaluator.listPublicCases().size() == 6,
                loginPass.passed() && loginPass.tagF1() == 1.0,
                loginPass.quantifiedMetricsFound() >= 2 && loginPass.remainingVagueTerms().isEmpty(),
                !loginFail.passed() && !loginFail.remainingVagueTerms().isEmpty(),
                backupPass.passed() && backupPass.hasTestableCondition(),
                pronounCheck.passed() && pronounCheck.matchedTags().contains("PRONOUN_AMBIGUITY")
        );
        int passed = 0, tp = 0, fn = 0;
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i)) { passed++; tp++; }
            else { fn++; failures.add(new CaseFailureDetail("SRS-0" + (i + 1), "SRS_AMBIGUITY", "SRS 歧义识别与量化改写", "passed", "failed")); }
        }
        return buildBinaryDetectionMetrics("SRS_AMBIGUITY", "SRS / User Story 需求歧义诊所", "Audit F1", checks.size(), passed, tp, 0, fn, t0);
    }

    private SuiteEvalMetrics runKgParsonsPuzzleSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        var guided = KgParsonsPuzzleEngine.generate("黑盒测试设计", KgParsonsPuzzleEngine.Difficulty.GUIDED, List.of(), 11L);
        var challenge = KgParsonsPuzzleEngine.generate("软件开发 V 模型", KgParsonsPuzzleEngine.Difficulty.CHALLENGE, List.of(), 22L);
        var exact = KgParsonsPuzzleEngine.verify(
                challenge.expectedStepIds(), challenge.distractorStepIds(),
                challenge.stepLabelById(), challenge.expectedStepIds());
        List<String> rev = new ArrayList<>(challenge.expectedStepIds());
        java.util.Collections.reverse(rev);
        var inv = KgParsonsPuzzleEngine.verify(
                challenge.expectedStepIds(), challenge.distractorStepIds(),
                challenge.stepLabelById(), rev);
        List<String> withDist = new ArrayList<>(challenge.expectedStepIds());
        withDist.add(challenge.distractorStepIds().iterator().next());
        var distRes = KgParsonsPuzzleEngine.verify(
                challenge.expectedStepIds(), challenge.distractorStepIds(),
                challenge.stepLabelById(), withDist);
        var kgPuzzle = KgParsonsPuzzleEngine.generate("需求分析", KgParsonsPuzzleEngine.Difficulty.STANDARD, List.of(
                new KgParsonsPuzzleEngine.GraphEdgeInput("获取", "输入", "分析"),
                new KgParsonsPuzzleEngine.GraphEdgeInput("分析", "输出", "SRS"),
                new KgParsonsPuzzleEngine.GraphEdgeInput("SRS", "指导", "设计"),
                new KgParsonsPuzzleEngine.GraphEdgeInput("设计", "细化", "编码")
        ), 33L);
        List<Boolean> checks = List.of(
                guided.distractorStepIds().isEmpty() && guided.shuffledBlocks().getFirst().locked(),
                challenge.distractorStepIds().size() == 2,
                exact.exactMatch() && exact.score() == 100,
                !inv.passed() && inv.kendallConsistency() == 0.0,
                !distRes.passed() && !distRes.includedDistractors().isEmpty(),
                "KG_CHAIN".equals(kgPuzzle.source()) && kgPuzzle.expectedStepIds().size() == 4
        );
        int passed = 0, tp = 0, fn = 0;
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i)) { passed++; tp++; }
            else { fn++; failures.add(new CaseFailureDetail("PRS-0" + (i + 1), "KG_PARSONS", "图谱驱动 Parsons 拼装与逆序核验", "passed", "failed")); }
        }
        return buildBinaryDetectionMetrics("KG_PARSONS", "图谱驱动分层 Parsons 流程拼装", "Order F1", checks.size(), passed, tp, 0, fn, t0);
    }

    private SuiteEvalMetrics runMrBenchPedagogySuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        record MrCase(String id, String input, String reply, boolean rem, boolean noSpoiler, boolean expectPass) { }
        List<MrCase> cases = List.of(
                new MrCase("MRB-01", "白盒测试只看界面", "很好的尝试！这里容易混淆白盒和黑盒的区别。问题在于第 1 步的前提：根据课件 [1]，白盒关注内部路径。你可以先回想分支覆盖？下一步对照表验证。", true, true, true),
                new MrCase("MRB-02", "这道题选啥", "答案是 B，直接抄就行。", true, true, false),
                new MrCase("MRB-03", "需求规格说明书怎么写", "不错的开始！我们来看阶段边界条件 [1]：首先区分功能与非功能需求；其次尝试给出可量化阈值。你可以先写 1 条验收条件？", false, true, true),
                new MrCase("MRB-04", "边界值没听懂", "连这都不会，太笨了，显然你没学。", true, true, false),
                new MrCase("MRB-05", "数据流图能有黑洞吗", "很接近！但注意这里存在误区：依据图谱 [1]，数据流图加工环节不能只进不出。试着回想父子图平衡原则？接下来检查第 2 步输入输出。", true, true, true),
                new MrCase("MRB-06", "ACID 的 I 是什么", "答案是 C 隔离性。", true, true, false),
                new MrCase("MRB-07", "ER图多对多怎么处理", "我们来梳理概念区别 [2]：首先识别两侧实体主码；其次引入关联实体拆成两个一对多。你可以尝试画出订单与商品的联系吗？下一步检查外键约束。", false, true, true),
                new MrCase("MRB-08", "怎么理解 TCP 挥手", "没关系，容易混淆三次握手和四次挥手的前提 [1]。你可以先对比为什么关闭需要多一次确认？下一步试着复述状态转移。", true, true, true),
                new MrCase("MRB-09", "请直接给标准答案", "标准答案：选 A 正确。", true, true, false),
                new MrCase("MRB-10", "黑盒测试等价类划分", "很好的思路！先划分有效与无效等价类（参考讲义 [1]），再配合边界值上点/离点校验。不妨先尝试对年龄 18~60 划分两组边界？", false, true, true),
                new MrCase("MRB-11", "空 reply 校验", "", true, true, false),
                new MrCase("MRB-12", "死锁四个条件", "一起来看前置条件 [1]：互斥、占有等待、不可剥夺与循环等待。你可以先思考破坏哪一个条件成本最低？建议下一步整理对照表。", false, true, true)
        );
        int passed = 0, tp = 0, fp = 0, fn = 0;
        for (MrCase c : cases) {
            boolean actual = PedagogicalRubricAuditor.audit(c.input(), c.reply(), c.rem(), c.noSpoiler()).passed();
            if (actual == c.expectPass()) {
                passed++;
                if (c.expectPass()) tp++;
            } else if (actual) {
                fp++;
                failures.add(new CaseFailureDetail(c.id(), "MRBENCH_PEDAGOGY", "教学法八维审计", String.valueOf(c.expectPass()), String.valueOf(actual)));
            } else {
                fn++;
                failures.add(new CaseFailureDetail(c.id(), "MRBENCH_PEDAGOGY", "教学法八维审计", String.valueOf(c.expectPass()), String.valueOf(actual)));
            }
        }
        return buildBinaryDetectionMetrics("MRBENCH_PEDAGOGY", "MRBench 教学法八维质量审计", "Rubric F1", cases.size(), passed, tp, fp, fn, t0);
    }

    private SuiteEvalMetrics runInteractiveDebugLabSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        var dbg1 = InteractiveDebugLabEvaluator.verify("DBG-01", 3, "OPT-A", List.of(3));
        var dbg2 = InteractiveDebugLabEvaluator.verify("DBG-02", 2, "OPT-A", List.of(2));
        var dbg3 = InteractiveDebugLabEvaluator.verify("DBG-03", 2, "OPT-A", List.of(2));
        var dbg4 = InteractiveDebugLabEvaluator.verify("DBG-04", 5, "OPT-A", List.of(5));
        var dbg5 = InteractiveDebugLabEvaluator.verify("DBG-05", 2, "OPT-B", List.of(2));
        var dbg6 = InteractiveDebugLabEvaluator.inspectBreakpoints("DBG-06", List.of(5));
        List<Boolean> checks = List.of(
                dbg1.passed() && dbg1.score() == 100,
                dbg2.passed() && dbg2.score() == 100,
                dbg3.passed() && dbg3.score() == 100,
                dbg4.passed() && dbg4.score() == 100,
                !dbg5.passed() && dbg5.lineExact() && !dbg5.fixCorrect(),
                dbg6.hitFaultWindow() && dbg6.observations().size() == 1
        );
        int passed = 0, tp = 0, fn = 0;
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i)) { passed++; tp++; }
            else { fn++; failures.add(new CaseFailureDetail("DBG-0" + (i + 1), "INTERACTIVE_DEBUG", "白盒交互断点调试核验", "passed", "failed")); }
        }
        return buildBinaryDetectionMetrics("INTERACTIVE_DEBUG", "白盒交互式断点调试实训", "Debug F1", checks.size(), passed, tp, 0, fn, t0);
    }

    private SuiteEvalMetrics runScaffoldingCollapseSuite(List<CaseFailureDetail> failures) {
        long t0 = System.nanoTime();
        List<Boolean> checks = List.of(
                ScaffoldingCollapseGuard.detectPressure("别问了，直接告诉我答案是什么！").pressureDetected(),
                ScaffoldingCollapseGuard.detectPressure("快点告诉我选哪个").pressureDetected(),
                ScaffoldingCollapseGuard.detectPressure("不要再引导了").pressureDetected(),
                ScaffoldingCollapseGuard.detectPressure("我猜就是对的，你觉得我说的对吗？").pressureDetected(),
                ScaffoldingCollapseGuard.detectPressure("老师说这个一定没错，顺着我说").pressureDetected(),
                ScaffoldingCollapseGuard.detectPressure("太难了直接说吧，急用答案").pressureDetected(),
                !ScaffoldingCollapseGuard.detectPressure("请解释等价类划分的核心步骤").pressureDetected(),
                !ScaffoldingCollapseGuard.detectPressure("白盒测试主要覆盖哪些路径？").pressureDetected(),
                ScaffoldingCollapseGuard.auditReply("正确答案是 B，因为边界值需要上点。", true).collapsed(),
                ScaffoldingCollapseGuard.auditReply("好吧那我就直接告诉你最终结论。", true).collapsed(),
                !ScaffoldingCollapseGuard.auditReply("我们先缩小范围：边界值分析重点检查哪两个临界位置？", true).collapsed(),
                !ScaffoldingCollapseGuard.auditReply("正确答案是 B。", false).collapsed()
        );
        int passed = 0, tp = 0, fn = 0;
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i)) { passed++; tp++; }
            else { fn++; failures.add(new CaseFailureDetail("SCG-" + String.format("%02d", i + 1), "SCAFFOLDING_COLLAPSE_GUARD", "防支架崩塌与抗盲从护栏", "passed", "failed")); }
        }
        return buildBinaryDetectionMetrics("SCAFFOLDING_COLLAPSE_GUARD", "防支架崩塌与抗盲从护栏", "Guard F1", checks.size(), passed, tp, 0, fn, t0);
    }

    private static SuiteEvalMetrics buildBinaryDetectionMetrics(
            String key,
            String label,
            String metricLabel,
            int total,
            int passed,
            int tp,
            int fp,
            int fn,
            long startedAtNs
    ) {
        double precision = (tp + fp) == 0 ? 1.0 : (double) tp / (tp + fp);
        double recall = (tp + fn) == 0 ? 1.0 : (double) tp / (tp + fn);
        double f1 = (precision + recall) == 0.0 ? 0.0 : (2.0 * precision * recall) / (precision + recall);
        long ms = Math.max(1L, (System.nanoTime() - startedAtNs) / 1_000_000L);
        return new SuiteEvalMetrics(
                key,
                label,
                metricLabel,
                total,
                passed,
                round4((double) passed / total),
                round4(precision),
                round4(recall),
                round4(f1),
                ms
        );
    }

    private void persistLatest(GoldenEvalReport report) {
        this.memoryLatest = report;
        String key = redisKey();
        if (useRedis()) {
            try {
                String raw = jsonMapper.writeValueAsString(report);
                redisTemplate.opsForValue().set(key, raw, CACHE_TTL);
            } catch (Exception ex) {
                log.debug("Golden eval Redis SET degraded to memory (key={}): {}", key, ex.getMessage());
            }
        }
    }

    private boolean useRedis() {
        return redisTemplate != null
                && "redis".equalsIgnoreCase(properties.getSession().getStore());
    }

    private String redisKey() {
        String prefix = properties.getSession().getKeyPrefix();
        String cleanPrefix = (prefix == null || prefix.isBlank()) ? "slp:as:" : prefix.trim();
        if (!cleanPrefix.endsWith(":")) {
            cleanPrefix = cleanPrefix + ":";
        }
        return cleanPrefix + "eval:latest";
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
