package edu.wfust.learning.ai.cache;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.AnswerResponse;
import edu.wfust.learning.ai.QaMode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SemanticTutorCacheTest {

    @Test
    void matchesEquivalentObjectiveQueriesAndIsolatesContextAndPersonalQueries() {
        SemanticTutorCache cache = new SemanticTutorCache();

        var q1 = new AnswerRequest("请问什么是黑盒测试？", QaMode.RANKED);
        var q2 = new AnswerRequest("解释一下黑盒测试", QaMode.RANKED);
        var withHistory = new AnswerRequest("请问什么是黑盒测试？", QaMode.RANKED, List.of("上一轮对话"), List.of());
        var personal = new AnswerRequest("我的黑盒测试掌握度怎么样？", QaMode.RANKED);
        var socratic = new AnswerRequest("请问什么是黑盒测试？", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), null, true);

        assertThat(cache.buildCacheKey(q1)).isEqualTo(cache.buildCacheKey(q2));
        assertThat(cache.isCacheable(q1)).isTrue();
        assertThat(cache.isCacheable(withHistory)).isFalse();
        assertThat(cache.isCacheable(personal)).isFalse();
        assertThat(cache.isCacheable(socratic)).isFalse();

        var resp = new AnswerResponse(
                "请问什么是黑盒测试？", QaMode.RANKED, "黑盒测试关注功能规格与输入输出 [1]。",
                List.of(), List.of(), true, 120L, "", null, null, null, null, null, null
        );
        cache.put(q1, resp);
        var hit = cache.get(q2);
        assertThat(hit).isPresent();
        assertThat(hit.get().answer()).contains("黑盒测试");
        assertThat(cache.hitCount()).isEqualTo(1L);
    }

    @Test
    void differentiatesLearnLmPedagogicalStylePresets() {
        SemanticTutorCache cache = new SemanticTutorCache();
        var auto = new AnswerRequest("什么是等价类划分", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), null, false, null, List.of(), "AUTO");
        var sprint = new AnswerRequest("什么是等价类划分", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), null, false, null, List.of(), "EXAM_SPRINT");
        assertThat(cache.buildCacheKey(auto)).isNotEqualTo(cache.buildCacheKey(sprint));
    }
}
