package edu.wfust.learning.platform.experiment;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * 覆盖文献四臂消融的 KM/eKM/rKM/entityOrderScore 指标、2026.2 套件扩展、CSV 导出与 4 臂 HTTP 客户端。
 */
class ExperimentMetricsLiteratureTest {
    private final ExperimentMetrics metrics = new ExperimentMetrics();

    @Test
    void computesKmEKmRKmAndEntityOrderScoreAcrossBoundaries() {
        // M = 0
        var empty = metrics.evaluate("任意回答", "", List.of());
        assertThat(empty.km()).isNull();
        assertThat(empty.eKm()).isNull();
        assertThat(empty.rKm()).isNull();
        assertThat(empty.entityOrderScore()).isNull();

        // M = 1 命中与未命中
        var singleHit = metrics.evaluate("讲解数据流图DFD概念", "", List.of("数据流图DFD"));
        assertThat(singleHit.km()).isEqualTo(1.0);
        assertThat(singleHit.eKm()).isEqualTo(1.0);
        assertThat(singleHit.rKm()).isEqualTo(1.0);
        assertThat(singleHit.entityOrderScore()).isEqualTo(1.0);

        var singleMiss = metrics.evaluate("讲解需求分析", "", List.of("数据流图DFD"));
        assertThat(singleMiss.km()).isZero();
        assertThat(singleMiss.eKm()).isZero();
        assertThat(singleMiss.rKm()).isZero();
        assertThat(singleMiss.entityOrderScore()).isZero();

        // M = 3, H = 0
        var multiMiss = metrics.evaluate("无关内容", "", List.of("甲", "乙", "丙"));
        assertThat(multiMiss.km()).isZero();
        assertThat(multiMiss.eKm()).isZero();
        assertThat(multiMiss.rKm()).isZero();
        assertThat(multiMiss.entityOrderScore()).isZero();

        // M = 3, H = 1 -> order = 0.5
        var multiOne = metrics.evaluate("这里只提到甲", "", List.of("甲", "乙", "丙"));
        assertThat(multiOne.km()).isEqualTo(1.0);
        assertThat(multiOne.eKm()).isZero();
        assertThat(multiOne.rKm()).isCloseTo(0.333333, within(0.00001));
        assertThat(multiOne.entityOrderScore()).isEqualTo(0.5);

        // M = 3, H = 3 正序 -> order = 1.0
        var ordered = metrics.evaluate("先定义甲，再展开乙，最后限定丙。", "", List.of("甲", "乙", "丙"));
        assertThat(ordered.km()).isEqualTo(1.0);
        assertThat(ordered.eKm()).isEqualTo(1.0);
        assertThat(ordered.rKm()).isEqualTo(1.0);
        assertThat(ordered.entityOrderScore()).isEqualTo(1.0);

        // M = 3, H = 3 逆序 1 对（乙、甲、丙 -> inv=1, 1 - 2*1/(3*2) = 2/3）
        var partialInv = metrics.evaluate("乙先出现，随后甲，最后丙。", "", List.of("甲", "乙", "丙"));
        assertThat(partialInv.entityOrderScore()).isCloseTo(0.666667, within(0.00001));

        // M = 3, H = 3 完全倒序 -> order = 0.0
        var reversed = metrics.evaluate("丙、乙、甲", "", List.of("甲", "乙", "丙"));
        assertThat(reversed.entityOrderScore()).isZero();
    }

    @Test
    void literatureSuiteContainsTenCasesWithoutRubricFieldsAndLegacySuiteStays20261() {
        var legacy = FixedExperimentSuite.getSuite();
        assertThat(legacy.suiteVersion()).isEqualTo("2026.1");
        assertThat(legacy.cases()).hasSize(8);

        var lit = FixedExperimentSuite.getLiteratureSuite();
        assertThat(lit.suiteVersion()).isEqualTo("2026.2");
        assertThat(lit.cases()).hasSize(10);
        assertThat(lit.cases()).extracting(FixedExperimentSuite.CaseItem::caseId)
                .contains("BLACK_WHITE_BOX_COMPARE", "DFD_PROCESS_RULES");
        assertThat(lit.cases().get(8).factCountTier()).isEqualTo(4);
        assertThat(lit.cases().get(9).factCountTier()).isEqualTo(4);

        Set<String> forbidden = Set.of(
                "answer", "correctanswer", "explanation", "referenceanswer",
                "expectedentities", "prompt", "systemprompt", "modeloutput", "credentials"
        );
        for (Field f : FixedExperimentSuite.CaseItem.class.getDeclaredFields()) {
            assertThat(forbidden).doesNotContain(f.getName().toLowerCase());
        }
        for (Method m : FixedExperimentSuite.CaseItem.class.getDeclaredMethods()) {
            assertThat(forbidden).doesNotContain(m.getName().toLowerCase());
        }
    }

    @Test
    void exportIncludesLiteratureMetricsAndExcludesPromptAndRubric() {
        var result = new java.util.LinkedHashMap<String, Object>();
        result.put("mode", "HYBRID_KG_PASSAGE");
        result.put("resultKey", "HYBRID_KG_PASSAGE");
        result.put("answer", "双源答案");
        result.put("prompt", "secret prompt");
        var eval = Map.<String, Object>of(
                "experimentType", "KG_LITERATURE",
                "referenceAnswer", "hidden ref",
                "metricsByMode", Map.of("HYBRID_KG_PASSAGE", Map.of(
                        "rougeL", 0.8, "bleu4", 0.5, "bleuOrder", 4,
                        "entityRecall", 1.0, "km", 1.0, "eKm", 1.0, "rKm", 1.0, "entityOrderScore", 0.67
                ))
        );
        var run = new AiExperimentController.ExperimentView("9", "对比问题", "2026-12-19T10:00:00", List.of(result), Map.of(), eval, null, null);
        var rows = new ExperimentExport().rows(List.of(run));
        assertThat(rows.getFirst())
                .containsEntry("km", 1.0)
                .containsEntry("eKm", 1.0)
                .containsEntry("rKm", 1.0)
                .containsEntry("entityOrderScore", 0.67)
                .doesNotContainKey("prompt")
                .doesNotContainKey("referenceAnswer");
        String csv = ExperimentExport.csv(rows);
        assertThat(csv).contains("entityRecall,km,eKm,rKm,entityOrderScore,manualRating")
                .contains("symbolicEntailment,contradictionRate,netFidelity,tripleCoverage,qualifierPreservation,faithfulnessRiskLevel")
                .doesNotContain("secret prompt", "hidden ref");
    }

    @Test
    void computesReferenceFreeFaithfulnessWhenTriplesPresentAndReturnsNullForDirectMode() {
        // DIRECT 模式（无三元组）忠实度字段必须诚实返回 null（严禁 0.0）
        var directScores = metrics.evaluate("黑盒与白盒区别", "黑盒测试关注外部功能规约。", "", List.of("黑盒测试"), List.of());
        assertThat(directScores.symbolicEntailment()).isNull();
        assertThat(directScores.contradictionRate()).isNull();
        assertThat(directScores.netFidelity()).isNull();
        assertThat(directScores.tripleCoverage()).isNull();
        assertThat(directScores.qualifierPreservation()).isNull();
        assertThat(directScores.faithfulnessRiskLevel()).isNull();

        // 含三元组与 BEKO 限定词模式
        var triples = List.of(
                new edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput(
                        1, "二分查找", "实现", "对数时间查找",
                        "二分查找在数组有序时实现O(log n)对数时间查找。",
                        List.of(new edu.wfust.learning.common.faithfulness.FaithfulnessModels.QualifierInput("condition", "数组有序")))
        );
        var grounded = metrics.evaluate(
                "二分查找", "当数组有序时，二分查找实现O(log n)对数时间查找[1]。", "", List.of("二分查找"), triples);
        assertThat(grounded.symbolicEntailment()).isEqualTo(1.0);
        assertThat(grounded.contradictionRate()).isZero();
        assertThat(grounded.netFidelity()).isEqualTo(1.0);
        assertThat(grounded.tripleCoverage()).isEqualTo(1.0);
        assertThat(grounded.qualifierPreservation()).isEqualTo(1.0);
        assertThat(grounded.faithfulnessRiskLevel()).isEqualTo("VERIFIED");
    }

    @Test
    void compareLiteraturePostsToEndpointAndValidatesExactFourArms() throws Exception {
        var auth = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/ai/compare/literature", e -> {
            auth.set(e.getRequestHeaders().getFirst("Authorization"));
            String payload = """
                    [
                      {"mode":"DIRECT","answer":"a"},
                      {"mode":"ABLATION_FLAT_TRIPLES","answer":"b"},
                      {"mode":"ABLATION_KGCDP_GROUPED","answer":"c"},
                      {"mode":"HYBRID_KG_PASSAGE","answer":"d"}
                    ]
                    """;
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            e.getResponseHeaders().set("Content-Type", "application/json");
            e.sendResponseHeaders(200, bytes.length);
            e.getResponseBody().write(bytes);
            e.close();
        });
        server.createContext("/api/ai/compare/literature-bad", e -> e.close());
        server.start();
        try {
            var client = new AiComparisonClient("http://127.0.0.1:" + server.getAddress().getPort());
            var four = client.compareLiterature("黑盒与白盒区别", "Bearer lit-token");
            assertThat(auth.get()).isEqualTo("Bearer lit-token");
            assertThat(four).hasSize(4);
        } finally {
            server.stop(0);
        }

        // 返回非 4 臂时抛 502
        var badServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        badServer.createContext("/api/ai/compare/literature", e -> {
            byte[] bytes = "[{\"mode\":\"DIRECT\",\"answer\":\"only-one\"}]".getBytes(StandardCharsets.UTF_8);
            e.getResponseHeaders().set("Content-Type", "application/json");
            e.sendResponseHeaders(200, bytes.length);
            e.getResponseBody().write(bytes);
            e.close();
        });
        badServer.start();
        try {
            var client = new AiComparisonClient("http://127.0.0.1:" + badServer.getAddress().getPort());
            assertThatThrownBy(() -> client.compareLiterature("q", "Bearer tok"))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode().value()).isEqualTo(502));
        } finally {
            badServer.stop(0);
        }
    }
}
