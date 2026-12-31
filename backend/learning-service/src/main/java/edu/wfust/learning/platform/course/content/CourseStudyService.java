package edu.wfust.learning.platform.course.content;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.checkin.CheckinService;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.StudyPlanMapper;
import edu.wfust.learning.platform.messaging.LearningEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;

@Service
@PreAuthorize("isAuthenticated()")
public class CourseStudyService {
    private static final Logger log = LoggerFactory.getLogger(CourseStudyService.class);
    private static final java.time.Duration OUTLINE_CACHE_TTL = java.time.Duration.ofMinutes(20);
    private final CourseMapper courses;
    private final CourseStudyMapper content;
    private final ObjectMapper json;
    private final LearningEventPublisher eventPublisher;
    private final StudyPlanMapper studyPlanMapper;
    private final Clock clock;
    private final RedisCacheClient cache;
    private final CheckinService checkinService;

    public CourseStudyService(CourseMapper courses, CourseStudyMapper content, ObjectMapper json) {
        this(courses, content, json, (LearningEventPublisher) null, (StudyPlanMapper) null, (Clock) null, (RedisCacheClient) null, (CheckinService) null);
    }

    CourseStudyService(CourseMapper courses, CourseStudyMapper content, ObjectMapper json, LearningEventPublisher eventPublisher) {
        this(courses, content, json, eventPublisher, (StudyPlanMapper) null, (Clock) null, (RedisCacheClient) null, (CheckinService) null);
    }

    CourseStudyService(CourseMapper courses, CourseStudyMapper content, ObjectMapper json, LearningEventPublisher eventPublisher,
                       StudyPlanMapper studyPlanMapper, Clock clock, RedisCacheClient cache) {
        this(courses, content, json, eventPublisher, studyPlanMapper, clock, cache, (CheckinService) null);
    }

    CourseStudyService(CourseMapper courses, CourseStudyMapper content, ObjectMapper json, LearningEventPublisher eventPublisher,
                       StudyPlanMapper studyPlanMapper, Clock clock, RedisCacheClient cache, CheckinService checkinService) {
        this.courses = courses;
        this.content = content;
        this.json = json;
        this.eventPublisher = eventPublisher;
        this.studyPlanMapper = studyPlanMapper;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.cache = cache;
        this.checkinService = checkinService;
    }

    public CourseStudyService(CourseMapper courses, CourseStudyMapper content, ObjectMapper json,
                              ObjectProvider<LearningEventPublisher> publisherProvider,
                              ObjectProvider<StudyPlanMapper> studyPlanMapperProvider,
                              ObjectProvider<Clock> clockProvider,
                              ObjectProvider<RedisCacheClient> cacheProvider) {
        this(courses, content, json, publisherProvider, studyPlanMapperProvider, clockProvider, cacheProvider, null);
    }

    @Autowired
    public CourseStudyService(CourseMapper courses, CourseStudyMapper content, ObjectMapper json,
                              ObjectProvider<LearningEventPublisher> publisherProvider,
                              ObjectProvider<StudyPlanMapper> studyPlanMapperProvider,
                              ObjectProvider<Clock> clockProvider,
                              ObjectProvider<RedisCacheClient> cacheProvider,
                              ObjectProvider<CheckinService> checkinServiceProvider) {
        this(courses, content, json,
                publisherProvider == null ? null : publisherProvider.getIfAvailable(),
                studyPlanMapperProvider == null ? null : studyPlanMapperProvider.getIfAvailable(),
                clockProvider == null ? null : clockProvider.getIfAvailable(),
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                checkinServiceProvider == null ? null : checkinServiceProvider.getIfAvailable());
    }
    public StudyView study(Long courseId, Long userId) {
        CachedCourseOutline outline = loadCourseOutline(courseId);
        var completed = new HashSet<>(content.completed(userId, courseId));
        int completedCount = 0;
        List<ChapterView> chapterViews = new java.util.ArrayList<>(outline.chapters().size());
        for (CachedChapter ch : outline.chapters()) {
            List<SectionView> sectionViews = new java.util.ArrayList<>(ch.sections().size());
            for (CachedSection s : ch.sections()) {
                boolean done = completed.contains(s.id());
                if (done) completedCount++;
                sectionViews.add(new SectionView(
                        s.id(), s.knowledgePointId(), s.knowledgePointName(), s.graphEntity(),
                        s.title(), s.objectives(), s.content(), s.resources(), done
                ));
            }
            chapterViews.add(new ChapterView(ch.id(), ch.name(), ch.description(), sectionViews));
        }
        return new StudyView(outline.courseId(), outline.name(), outline.code(), outline.term(), outline.description(),
                outline.totalSections(), completedCount, chapterViews);
    }

    private CachedCourseOutline loadCourseOutline(Long courseId) {
        if (cache != null && courseId != null) {
            String catalogVer = cache.currentVersion(RedisKeys.catalogVersion());
            String key = RedisKeys.courseOutline(catalogVer, courseId);
            return cache.getOrLoad(key, CachedCourseOutline.class, OUTLINE_CACHE_TTL, () -> buildCourseOutline(courseId));
        }
        return buildCourseOutline(courseId);
    }

    private CachedCourseOutline buildCourseOutline(Long courseId) {
        var course = enabledCourse(courseId);
        var rows = content.sections(courseId);
        var cachedSections = rows.stream().map(s -> new CachedSection(
                s.id(), s.knowledgePointId(), s.knowledgePointName(), s.graphEntity(), s.title(),
                read(s.objectivesJson(), new TypeReference<List<String>>() { }),
                read(s.contentJson(), new TypeReference<List<ContentBlock>>() { }),
                read(s.resourcesJson(), new TypeReference<List<Resource>>() { })
        )).toList();
        var chapterViews = content.chapters(courseId).stream().map(ch -> new CachedChapter(
                ch.id(), ch.name(), ch.description(),
                java.util.stream.IntStream.range(0, rows.size())
                        .filter(i -> ch.id().equals(rows.get(i).chapterId()))
                        .mapToObj(cachedSections::get)
                        .toList()
        )).toList();
        return new CachedCourseOutline(course.getId(), course.getName(), course.getCode(), course.getTerm(),
                course.getDescription(), cachedSections.size(), chapterViews);
    }
    @Transactional
    public ProgressView saveProgress(Long courseId, Long sectionId, Long userId, boolean completed) {
        enabledCourse(courseId);
        if (content.sections(courseId).stream().noneMatch(s -> s.id().equals(sectionId)))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "本课程中不存在此学习小节");
        // 仅在“未读 -> 已读”真实跃迁时触发签到金星升级，先读取原状态再覆盖写入
        Boolean wasCompleted = (completed && checkinService != null)
                ? content.findCompleted(userId, sectionId)
                : null;
        content.saveProgress(userId, sectionId, completed);
        if (completed && studyPlanMapper != null) {
            try {
                StudyPlanMapper.PlanRow todayPlan = studyPlanMapper.findPlan(userId, LocalDate.now(clock));
                if (todayPlan != null && todayPlan.id() != null) {
                    studyPlanMapper.completePendingTaskByTypeAndTarget(
                            userId, todayPlan.id(), "READING", sectionId, LocalDateTime.now(clock));
                }
            } catch (RuntimeException ex) {
                log.warn("课程阅读打卡同步学习计划失败 userId={} sectionId={}: {}", userId, sectionId, ex.getMessage());
            }
        }
        if (eventPublisher != null) {
            eventPublisher.publishCourseProgressUpdated(userId, sectionId, completed);
        }
        if (cache != null) {
            cache.runAfterCommit(() -> {
                cache.delete(RedisKeys.dashboardOverview(userId), RedisKeys.recommendation(userId));
                cache.bumpVersion(RedisKeys.teachingDashboardVersion());
                cache.bumpVersion(RedisKeys.userReportVersion(userId));
            });
        }
        if (completed && checkinService != null && userId != null && !Boolean.TRUE.equals(wasCompleted)) {
            try {
                checkinService.recordStudyQualificationAfterCommit(userId, "READING");
            } catch (RuntimeException ex) {
                log.warn("课程阅读签到金星钩子调用失败 userId={} sectionId={}: {}", userId, sectionId, ex.getMessage());
            }
        }
        return new ProgressView(sectionId, completed);
    }
    private edu.wfust.learning.platform.entity.CourseEntity enabledCourse(Long courseId) {
        var course = courses.selectById(courseId);
        if (course == null || !Boolean.TRUE.equals(course.getEnabled())) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "课程不存在或已停用");
        return course;
    }
    private <T> T read(String value, TypeReference<T> type) { return json.readValue(value, type); }
    public record Resource(String title, String url, String description) { }
    public record ContentBlock(String heading, List<String> paragraphs) { }
    record CachedSection(Long id, Long knowledgePointId, String knowledgePointName, String graphEntity, String title,
                         List<String> objectives, List<ContentBlock> content, List<Resource> resources) { }
    record CachedChapter(Long id, String name, String description, List<CachedSection> sections) { }
    record CachedCourseOutline(Long courseId, String name, String code, String term, String description,
                               int totalSections, List<CachedChapter> chapters) { }
    public record SectionView(Long id, Long knowledgePointId, String knowledgePointName, String graphEntity, String title,
        List<String> objectives, List<ContentBlock> content, List<Resource> resources, boolean completed) { }
    public record ChapterView(Long id, String name, String description, List<SectionView> sections) { }
    public record StudyView(Long courseId, String name, String code, String term, String description,
        int totalSections, int completedSections, List<ChapterView> chapters) { }
    public record ProgressView(Long sectionId, boolean completed) { }
}
