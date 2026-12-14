package edu.wfust.learning.platform.knowledge;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
class KnowledgeControllerTest {
    @Test void graphCollapsesRepeatedRelationsAndIgnoresMalformedTriples(){
        var python=mock(PythonGraphClient.class);
        when(python.retrieve("UML",200)).thenReturn(new PythonGraphClient.PythonGraphResponse("UML",List.of(),List.of(
            new PythonGraphClient.Triple("UML","包含","类图",.8),new PythonGraphClient.Triple("UML","包含","类图",.9),new PythonGraphClient.Triple(null,"坏数据","类图",0)),"prompt",true,"original"));
        var graph=new KnowledgeController(python).graph("UML");
        assertThat(graph.nodes()).hasSize(2);assertThat(graph.edges()).singleElement().satisfies(edge->assertThat(edge.score()).isEqualTo(.9));
        assertThat(graph.evidence()).hasSize(2);
    }

    @SuppressWarnings("unchecked")
    @Test void cachesNonEmptyGraphResponsesAndNeverCachesFailuresOrEmptyNodes() {
        var python = mock(PythonGraphClient.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        Map<String, String> store = new HashMap<>();
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> store.get(inv.<String>getArgument(0)));
        doAnswer(inv -> {
            store.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));

        var cache = new RedisCacheClient(redis, JsonMapper.builder().build(), true);
        var controller = new KnowledgeController(python, cache);

        // 1. 有效节点写入缓存并命中二次查询
        when(python.retrieve("需求分析", 200)).thenReturn(new PythonGraphClient.PythonGraphResponse(
                "需求分析", List.of(),
                List.of(new PythonGraphClient.Triple("需求分析", "包含", "数据流图", 0.95)),
                "p", true, "original"));
        assertThat(controller.graph(" 需求分析 ").nodes()).hasSize(2);
        assertThat(controller.graph("需求分析").nodes()).hasSize(2);
        verify(python, times(1)).retrieve("需求分析", 200);

        // 2. 空节点不写入缓存
        when(python.retrieve("冷门节点", 200)).thenReturn(new PythonGraphClient.PythonGraphResponse(
                "冷门节点", List.of(), List.of(), "p", false, "original"));
        assertThat(controller.graph("冷门节点").nodes()).isEmpty();
        assertThat(controller.graph("冷门节点").nodes()).isEmpty();
        verify(python, times(2)).retrieve("冷门节点", 200);

        // 3. 服务异常原样向上抛出且不写缓存
        when(python.retrieve("故障节点", 200)).thenThrow(new RestClientException("down"));
        assertThatThrownBy(() -> controller.graph("故障节点")).isInstanceOf(RestClientException.class);
    }

    @SuppressWarnings("unchecked")
    @Test void preservesTripleProvenanceAcrossControllerAndRedisCacheRoundTrip() {
        var python = mock(PythonGraphClient.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        Map<String, String> store = new HashMap<>();
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> store.get(inv.<String>getArgument(0)));
        doAnswer(inv -> {
            store.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));

        var provenance = new PythonGraphClient.TripleProvenance(
                "CH3项目可行性研究.pptx",
                "可行性研究任务",
                List.of(6),
                "最后输出（完成结果）是“问题定义报告”",
                List.of(new PythonGraphClient.TripleQualifier("scope", "拟研发的新软件"))
        );
        when(python.retrieve("问题定义", 200)).thenReturn(new PythonGraphClient.PythonGraphResponse(
                "问题定义", List.of(),
                List.of(new PythonGraphClient.Triple("问题定义", "输出", "问题定义报告", 0.94, provenance)),
                "p", true, "original"));

        var cache = new RedisCacheClient(redis, JsonMapper.builder().build(), true);
        var controller = new KnowledgeController(python, cache);

        var first = controller.graph("问题定义");
        var cached = controller.graph("问题定义");
        verify(python, times(1)).retrieve("问题定义", 200);
        assertThat(first.evidence()).hasSize(1);
        assertThat(cached.evidence()).hasSize(1);
        assertThat(store.values().iterator().next()).contains("CH3项目可行性研究.pptx").contains("拟研发的新软件");
    }

    @SuppressWarnings("unchecked")
    @Test void isolatesGraphCacheKeysAcrossGraphSpacesAndPreservesSubjectName() {
        var pythonSpace2 = mock(PythonGraphClient.class);
        var pythonSpace3 = mock(PythonGraphClient.class);
        when(pythonSpace2.spaceId()).thenReturn(2);
        when(pythonSpace3.spaceId()).thenReturn(3);
        when(pythonSpace2.retrieve("MySQL", 200)).thenReturn(new PythonGraphClient.PythonGraphResponse(
                "MySQL", List.of(),
                List.of(new PythonGraphClient.Triple("MySQL", "类型", "Space2关系", 0.8)),
                "p", true, "original"));
        var prov3 = new PythonGraphClient.TripleProvenance(
                "02_MySQL数据库.pptx", "Dao", List.of(2), "MySQL 开源免费的中小型数据库。",
                List.of(), "02_mysql_database", "MySQL与数据库");
        when(pythonSpace3.retrieve("MySQL", 200)).thenReturn(new PythonGraphClient.PythonGraphResponse(
                "MySQL", List.of(),
                List.of(new PythonGraphClient.Triple("MySQL", "产品", "开源免费的中小型数据库", 0.95, prov3)),
                "p", true, "original"));

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        Map<String, String> store = new HashMap<>();
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> store.get(inv.<String>getArgument(0)));
        doAnswer(inv -> {
            store.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));

        var cache = new RedisCacheClient(redis, JsonMapper.builder().build(), true);
        var ctrl2 = new KnowledgeController(pythonSpace2, cache);
        var ctrl3 = new KnowledgeController(pythonSpace3, cache);

        var res2 = ctrl2.graph("MySQL");
        var res3 = ctrl3.graph("MySQL");
        assertThat(res2.edges()).singleElement().satisfies(e -> assertThat(e.target()).isEqualTo("Space2关系"));
        assertThat(res3.edges()).singleElement().satisfies(e -> assertThat(e.target()).isEqualTo("开源免费的中小型数据库"));
        assertThat(store).hasSize(2);
        assertThat(store.values()).anyMatch(json -> json.contains("MySQL与数据库"));
    }
}
