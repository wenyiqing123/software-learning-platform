package edu.wfust.learning.platform.practice;

import edu.wfust.learning.platform.mapper.AdaptivePracticeMapper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdaptivePracticeServiceTest {
    private final AdaptivePracticeMapper mapper=mock(AdaptivePracticeMapper.class);
    private final AdaptivePracticeService service=new AdaptivePracticeService(mapper,JsonMapper.builder().build());
    @Test void selectsDueWrongAndWeakQuestionsWithReasons(){
        var due=new AdaptivePracticeMapper.Candidate();due.setQuestionId(2L);due.setStem("复习题");due.setKnowledgePointId(1L);due.setKnowledgePointName("数据流图");due.setMastery(20.0);due.setWrongCount(2);due.setDue(true);due.setDifficulty(3);
        var weak=new AdaptivePracticeMapper.Candidate();weak.setQuestionId(1L);weak.setStem("薄弱题");weak.setKnowledgePointId(1L);weak.setKnowledgePointName("数据流图");weak.setMastery(10.0);weak.setWrongCount(0);weak.setDue(false);weak.setDifficulty(2);
        when(mapper.candidates(7L,null,30)).thenReturn(List.of(weak,due));
        var result=service.recommend(7,null,10);
        assertThat(result).extracting(AdaptivePracticeService.Item::questionId).containsExactly(2L,1L);
        assertThat(result.get(0).reason()).contains("复习时间");
    }

    @Test
    void doesNotMisclassifyUnlockedPrerequisiteOmittedFromLimitedCandidates() {
        var advanced = new AdaptivePracticeMapper.Candidate();
        advanced.setQuestionId(20L);
        advanced.setStem("进阶题");
        advanced.setKnowledgePointId(2L);
        advanced.setKnowledgePointName("架构设计");
        advanced.setPrerequisitesJson("[1]");
        advanced.setMastery(40.0);
        advanced.setWrongCount(0);
        advanced.setDue(false);
        advanced.setDifficulty(2);

        when(mapper.candidates(7L, null, 3)).thenReturn(List.of(advanced));
        when(mapper.allUserMastery(7L)).thenReturn(List.of(
                new AdaptivePracticeMapper.UserMasteryRow(1L, 50.0, 88.0, java.time.LocalDateTime.now().minusDays(20))
        ));

        var result = service.recommend(7, null, 1);
        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.questionId()).isEqualTo(20L);
            assertThat(item.reason()).doesNotContain("先修知识点尚未完全掌握");
        });
    }

    @Test void rejectsUnsafeLimit(){assertThatThrownBy(()->service.recommend(7,null,31)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);}

    @Test
    void matchesNoviceWithZpdDifficultyDemotesBlockedItemsAndBalancesExposure() {
        var hardBlocked = new AdaptivePracticeMapper.Candidate();
        hardBlocked.setQuestionId(101L); hardBlocked.setStem("高难阻塞题"); hardBlocked.setKnowledgePointId(10L);
        hardBlocked.setKnowledgePointName("架构演进"); hardBlocked.setPrerequisitesJson("[99]");
        hardBlocked.setMastery(15.0); hardBlocked.setWrongCount(0); hardBlocked.setDue(false); hardBlocked.setDifficulty(5);

        var easyMatchedA = new AdaptivePracticeMapper.Candidate();
        easyMatchedA.setQuestionId(102L); easyMatchedA.setStem("基础契合题A"); easyMatchedA.setKnowledgePointId(1L);
        easyMatchedA.setKnowledgePointName("需求分析"); easyMatchedA.setMastery(15.0); easyMatchedA.setWrongCount(0);
        easyMatchedA.setDue(false); easyMatchedA.setDifficulty(1);

        var sameKpSecond = new AdaptivePracticeMapper.Candidate();
        sameKpSecond.setQuestionId(103L); sameKpSecond.setStem("基础契合题B"); sameKpSecond.setKnowledgePointId(1L);
        sameKpSecond.setKnowledgePointName("需求分析"); sameKpSecond.setMastery(15.0); sameKpSecond.setWrongCount(0);
        sameKpSecond.setDue(false); sameKpSecond.setDifficulty(1);

        var otherKpMatched = new AdaptivePracticeMapper.Candidate();
        otherKpMatched.setQuestionId(104L); otherKpMatched.setStem("建模契合题"); otherKpMatched.setKnowledgePointId(2L);
        otherKpMatched.setKnowledgePointName("数据流图"); otherKpMatched.setMastery(18.0); otherKpMatched.setWrongCount(0);
        otherKpMatched.setDue(false); otherKpMatched.setDifficulty(2);

        when(mapper.candidates(7L, null, 9)).thenReturn(List.of(hardBlocked, easyMatchedA, sameKpSecond, otherKpMatched));
        when(mapper.allUserMastery(7L)).thenReturn(List.of());

        var result = service.recommend(7L, null, 3);
        assertThat(result).hasSize(3);
        // 新手优先命中低难契合题，前两题分散覆盖两个不同知识点，阻塞难题排在后面
        assertThat(result.get(0).knowledgePointId()).isIn(1L, 2L);
        assertThat(result.get(1).knowledgePointId()).isNotEqualTo(result.get(0).knowledgePointId());
        assertThat(result.get(0).predictedCorrectRate()).isBetween(0.45, 0.90);
        assertThat(result.get(0).fisherInfo()).isGreaterThan(0.0);
        assertThat(result).extracting(AdaptivePracticeService.Item::questionId).doesNotContain(101L);
    }
}
