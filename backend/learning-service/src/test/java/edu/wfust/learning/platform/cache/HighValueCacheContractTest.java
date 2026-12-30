package edu.wfust.learning.platform.cache;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import edu.wfust.learning.platform.course.CourseController;
import edu.wfust.learning.platform.course.content.CourseStudyMapper;
import edu.wfust.learning.platform.course.content.CourseStudyService;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.entity.MicroLessonDraftEntity;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.LearningReportMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.microcourse.AiMicroLessonClient;
import edu.wfust.learning.platform.mapper.MicroLessonMapper;
import edu.wfust.learning.platform.microcourse.MicroLessonService;
import edu.wfust.learning.platform.report.LearningReportService;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HighValueCacheContractTest {
    private final ObjectMapper json = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-30T12:00:00Z"), ZoneOffset.UTC);

    private static RedisCacheClient inMemoryCache(ObjectMapper json, Map<String, String> store) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            store.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(redis.delete(anyString())).thenAnswer(inv -> store.remove(inv.getArgument(0, String.class)) != null);
        return new RedisCacheClient(redis, json, true);
    }

    @Test
    void courseOutlineCachesStaticBodyAndMergesUserCompletionPerRequest() {
        var store = new ConcurrentHashMap<String, String>();
        var cache = inMemoryCache(json, store);
        var courseMapper = mock(CourseMapper.class);
        var studyMapper = mock(CourseStudyMapper.class);

        var course = new CourseEntity();
        course.setId(10L);
        course.setName("软件工程");
        course.setCode("SE101");
        course.setTerm("2026秋");
        course.setDescription("核心课");
        course.setEnabled(true);
        when(courseMapper.selectById(10L)).thenReturn(course);
        when(studyMapper.chapters(10L)).thenReturn(List.of(new CourseStudyMapper.ChapterRow(1L, 10L, "第一章", "简介", 1)));
        when(studyMapper.sections(10L)).thenReturn(List.of(
                new CourseStudyMapper.SectionRow(101L, 10L, 1L, 501L, "需求概述", "[\"理解用例\"]", "[]", "[]", 1, "需求分析", "需求分析")
        ));
        when(studyMapper.completed(11L, 10L)).thenReturn(List.of(101L));
        when(studyMapper.completed(12L, 10L)).thenReturn(List.of());

        var beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("cache", cache);
        beanFactory.addBean("clock", clock);
        var service = new CourseStudyService(
                courseMapper, studyMapper, json,
                beanFactory.getBeanProvider(edu.wfust.learning.platform.messaging.LearningEventPublisher.class),
                beanFactory.getBeanProvider(edu.wfust.learning.platform.mapper.StudyPlanMapper.class),
                beanFactory.getBeanProvider(Clock.class),
                beanFactory.getBeanProvider(RedisCacheClient.class)
        );

        var u1 = service.study(10L, 11L);
        var u2 = service.study(10L, 12L);

        assertThat(u1.completedSections()).isEqualTo(1);
        assertThat(u2.completedSections()).isZero();
        verify(studyMapper, times(1)).sections(10L);
        verify(studyMapper, times(1)).chapters(10L);

        // catalogVersion 递增后旧轮廓失效并回源
        cache.bumpVersion(RedisKeys.catalogVersion());
        service.study(10L, 11L);
        verify(studyMapper, times(2)).sections(10L);
    }

    @Test
    void knowledgePointCatalogIsCachedAndInvalidatedByCatalogVersion() {
        var store = new ConcurrentHashMap<String, String>();
        var cache = inMemoryCache(json, store);
        var courseMapper = mock(CourseMapper.class);
        var pointMapper = mock(KnowledgePointMapper.class);
        var masteryMapper = mock(KnowledgeMasteryMapper.class);

        var kp = new KnowledgePointEntity();
        kp.setId(501L);
        kp.setCourseId(10L);
        kp.setChapterId(1L);
        kp.setName("需求分析");
        kp.setGraphEntity("需求分析");
        kp.setSortOrder(1);
        kp.setEnabled(true);
        when(pointMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(kp));
        when(masteryMapper.selectList(any(QueryWrapper.class))).thenReturn(List.<KnowledgeMasteryEntity>of());

        var beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("cache", cache);
        beanFactory.addBean("clock", clock);
        var controller = new CourseController(courseMapper, pointMapper, masteryMapper,
                beanFactory.getBeanProvider(Clock.class),
                beanFactory.getBeanProvider(RedisCacheClient.class));
        var auth = new UsernamePasswordAuthenticationToken("11", "n/a", List.of(new SimpleGrantedAuthority("ROLE_STUDENT")));

        assertThat(controller.knowledgePoints(10L, auth)).hasSize(1);
        assertThat(controller.knowledgePoints(10L, auth)).hasSize(1);
        verify(pointMapper, times(1)).selectList(any(QueryWrapper.class));

        cache.bumpVersion(RedisKeys.catalogVersion());
        controller.knowledgePoints(10L, auth);
        verify(pointMapper, times(2)).selectList(any(QueryWrapper.class));
    }

    @Test
    void publishedMicroLessonCachesHitAndInvalidatesOnCatalogBump() {
        var store = new ConcurrentHashMap<String, String>();
        var cache = inMemoryCache(json, store);
        var courses = mock(CourseMapper.class);
        var study = mock(CourseStudyMapper.class);
        var points = mock(KnowledgePointMapper.class);
        var questions = mock(QuizQuestionMapper.class);
        var drafts = mock(MicroLessonMapper.class);
        var graph = mock(edu.wfust.learning.platform.knowledge.PythonGraphClient.class);
        var ai = mock(AiMicroLessonClient.class);

        var course = new CourseEntity();
        course.setId(10L);
        course.setEnabled(true);
        when(courses.selectById(10L)).thenReturn(course);
        var draft = new MicroLessonDraftEntity();
        draft.setId(77L);
        draft.setCourseId(10L);
        draft.setSectionId(101L);
        draft.setTitle("需求微课");
        draft.setStatus("PUBLISHED");
        draft.setSummary("摘要");
        draft.setGeneratedText("正文");
        draft.setObjectivesJson("[]");
        draft.setTriplesJson("[]");
        draft.setCommonErrorsJson("[]");
        draft.setSelfTestJson("[]");
        draft.setPrerequisitesJson("[]");
        draft.setEvidenceJson("null");
        when(drafts.published(10L, 101L)).thenReturn(draft);
        when(study.section(10L, 101L)).thenReturn(
                new CourseStudyMapper.SectionRow(101L, 10L, 1L, 501L, "需求微课", "[]", "[]", "[]", 1, "需求分析", "需求分析")
        );

        var bf = new StaticListableBeanFactory();
        bf.addBean("cache", cache);
        var service = new MicroLessonService(
                courses, study, points, questions, drafts, graph, ai, json, clock,
                bf.getBeanProvider(org.springframework.transaction.support.TransactionTemplate.class),
                bf.getBeanProvider(edu.wfust.learning.platform.mapper.CognitiveDiagnosisCycleMapper.class),
                bf.getBeanProvider(RedisCacheClient.class),
                bf.getBeanProvider(edu.wfust.learning.platform.seed.Space3TeachingAssetBootstrap.class)
        );

        assertThat(service.published(10L, 101L).id()).isEqualTo(77L);
        assertThat(service.published(10L, 101L).id()).isEqualTo(77L);
        verify(drafts, times(1)).published(10L, 101L);

        cache.bumpVersion(RedisKeys.catalogVersion());
        assertThat(service.published(10L, 101L).id()).isEqualTo(77L);
        verify(drafts, times(2)).published(10L, 101L);
    }

    @Test
    void learningReportCachesPerUserAndInvalidatesWhenUserReportVersionBumps() {
        var store = new ConcurrentHashMap<String, String>();
        var cache = inMemoryCache(json, store);
        var reportMapper = mock(LearningReportMapper.class);
        var courseMapper = mock(CourseMapper.class);
        when(reportMapper.knowledge(anyLong(), any())).thenReturn(List.of());
        when(reportMapper.reading(anyLong(), any(), any(), any())).thenReturn(new LearningReportMapper.ReadingSummary(1L, 1L, 1L));
        when(reportMapper.practice(anyLong(), any(), any(), any())).thenReturn(new LearningReportMapper.PracticeSummary(2L, 1L));
        when(reportMapper.reviews(anyLong(), any(), any(), any())).thenReturn(new LearningReportMapper.ReviewSummary(0L, 0L));
        when(reportMapper.plans(anyLong(), any(LocalDate.class), any(LocalDate.class))).thenReturn(new LearningReportMapper.PlanSummary(0L, 0L, 0L, 0L));
        when(reportMapper.wrongRemediation(anyLong(), any(), any(), any())).thenReturn(null);

        var service = Mockito.spy(new LearningReportService(reportMapper, courseMapper, clock));
        // 经由反射注入包级 setter
        try {
            var m = LearningReportService.class.getDeclaredMethod("setCache", RedisCacheClient.class);
            m.setAccessible(true);
            m.invoke(service, cache);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }

        service.report(11L, 7, null);
        service.report(11L, 7, null);
        verify(reportMapper, times(1)).knowledge(11L, null);

        cache.bumpVersion(RedisKeys.userReportVersion(11L));
        service.report(11L, 7, null);
        verify(reportMapper, times(2)).knowledge(11L, null);
    }
}
