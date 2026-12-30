package edu.wfust.learning.platform.course;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api")
@Validated
public class CourseController {
    private static final Duration COURSE_CACHE_TTL = Duration.ofMinutes(10);
    private static final Duration KP_CATALOG_CACHE_TTL = Duration.ofMinutes(15);

    private final CourseMapper courseMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final KnowledgeMasteryMapper masteryMapper;
    private final Clock clock;
    private final RedisCacheClient cache;
    private final MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();

    public CourseController(CourseMapper courseMapper, KnowledgePointMapper knowledgePointMapper, KnowledgeMasteryMapper masteryMapper) {
        this(courseMapper, knowledgePointMapper, masteryMapper, MasteryRetentionPolicy.DEFAULT_CLOCK);
    }

    public CourseController(CourseMapper courseMapper, KnowledgePointMapper knowledgePointMapper,
                            KnowledgeMasteryMapper masteryMapper, Clock clock) {
        this.courseMapper = courseMapper;
        this.knowledgePointMapper = knowledgePointMapper;
        this.masteryMapper = masteryMapper;
        this.clock = clock == null ? MasteryRetentionPolicy.DEFAULT_CLOCK : clock;
        this.cache = null;
    }

    @Autowired
    public CourseController(CourseMapper courseMapper, KnowledgePointMapper knowledgePointMapper,
                            KnowledgeMasteryMapper masteryMapper,
                            ObjectProvider<Clock> clockProvider,
                            ObjectProvider<RedisCacheClient> cacheProvider) {
        this.courseMapper = courseMapper;
        this.knowledgePointMapper = knowledgePointMapper;
        this.masteryMapper = masteryMapper;
        Clock providedClock = clockProvider == null ? null : clockProvider.getIfAvailable();
        this.clock = providedClock == null ? MasteryRetentionPolicy.DEFAULT_CLOCK : providedClock;
        this.cache = cacheProvider == null ? null : cacheProvider.getIfAvailable();
    }

    @GetMapping("/courses")
    public List<CourseView> courses() {
        String key = RedisKeys.courseCatalog();
        if (cache != null) {
            var cached = cache.get(key, new TypeReference<List<CourseView>>() { });
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        List<CourseView> list = courseMapper.selectList(new QueryWrapper<CourseEntity>().eq("enabled", true).orderByAsc("id")).stream()
                .map(course -> new CourseView(course.getId(), course.getCode(), course.getName(), course.getTerm(), course.getDescription(), course.getGraphSpaceId()))
                .toList();
        if (cache != null) {
            cache.set(key, list, COURSE_CACHE_TTL);
        }
        return list;
    }

    @org.springframework.security.access.prepost.PreAuthorize("hasRole('STUDENT')")
    @GetMapping("/knowledge/points")
    public List<KnowledgePointView> knowledgePoints(@RequestParam(required = false) Long courseId, Authentication authentication) {
        long userId = Long.parseLong(authentication.getName());
        Map<Long, MasteryRetentionPolicy.RetentionSnapshot> retentionByPoint = masteryMapper
                .selectList(new QueryWrapper<KnowledgeMasteryEntity>().eq("user_id", userId))
                .stream()
                .collect(Collectors.toMap(
                        KnowledgeMasteryEntity::getKnowledgePointId,
                        row -> retentionPolicy.evaluate(row, clock),
                        (first, second) -> second
                ));
        List<CachedKnowledgePoint> catalogPoints = loadEnabledKnowledgePoints(courseId);
        return catalogPoints.stream()
                .map(point -> {
                    MasteryRetentionPolicy.RetentionSnapshot snapshot =
                            retentionByPoint.getOrDefault(point.id(), MasteryRetentionPolicy.RetentionSnapshot.EMPTY);
                    return new KnowledgePointView(
                            point.id(),
                            point.courseId(),
                            point.chapterId(),
                            point.name(),
                            point.graphEntity(),
                            point.description(),
                            point.sortOrder(),
                            snapshot.currentMastery(),
                            snapshot.peakMastery(),
                            snapshot.effectiveMastery(),
                            snapshot.daysSinceLastPractice(),
                            snapshot.reviewUrgency().name()
                    );
                })
                .toList();
    }

    private List<CachedKnowledgePoint> loadEnabledKnowledgePoints(Long courseId) {
        if (cache != null) {
            String catalogVer = cache.currentVersion(RedisKeys.catalogVersion());
            String key = RedisKeys.knowledgePointCatalog(catalogVer, courseId);
            var cached = cache.get(key, new TypeReference<List<CachedKnowledgePoint>>() { });
            if (cached.isPresent()) {
                return cached.get();
            }
            List<CachedKnowledgePoint> loaded = queryEnabledKnowledgePoints(courseId);
            cache.set(key, loaded, KP_CATALOG_CACHE_TTL);
            return loaded;
        }
        return queryEnabledKnowledgePoints(courseId);
    }

    private List<CachedKnowledgePoint> queryEnabledKnowledgePoints(Long courseId) {
        QueryWrapper<KnowledgePointEntity> query = new QueryWrapper<KnowledgePointEntity>().eq("enabled", true)
                .inSql("course_id", "SELECT id FROM course WHERE enabled = 1").orderByAsc("sort_order");
        if (courseId != null) query.eq("course_id", courseId);
        return knowledgePointMapper.selectList(query).stream()
                .map(point -> new CachedKnowledgePoint(
                        point.getId(), point.getCourseId(), point.getChapterId(),
                        point.getName(), point.getGraphEntity(), point.getDescription(),
                        point.getSortOrder(), point.getPrerequisitesJson()
                ))
                .toList();
    }

    public record CachedKnowledgePoint(Long id, Long courseId, Long chapterId, String name, String graphEntity,
                                       String description, Integer sortOrder, String prerequisitesJson) { }

    public record CourseView(Long id, String code, String name, String term, String description, Integer graphSpaceId) { }

    public record KnowledgePointView(Long id, Long courseId, Long chapterId, String name, String graphEntity,
                                     String description, Integer sortOrder, double mastery,
                                     Double peakMastery, Double effectiveMastery, Long daysSinceLastPractice,
                                     String reviewUrgency) {
        public KnowledgePointView(Long id, Long courseId, Long chapterId, String name, String graphEntity,
                                  String description, Integer sortOrder, double mastery) {
            this(id, courseId, chapterId, name, graphEntity, description, sortOrder, mastery,
                    mastery, mastery, 0L, "FRESH");
        }
    }
}
