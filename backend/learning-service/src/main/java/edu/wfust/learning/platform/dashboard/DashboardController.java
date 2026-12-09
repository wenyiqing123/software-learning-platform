package edu.wfust.learning.platform.dashboard;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.QuizAttemptMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

@RestController
@RequestMapping("/api/dashboard")
@PreAuthorize("hasRole('STUDENT')")
public class DashboardController {
    private static final Duration OVERVIEW_CACHE_TTL = Duration.ofMinutes(2);

    private final QuizAttemptMapper attempts;
    private final WrongQuestionMapper wrongQuestions;
    private final KnowledgeMasteryMapper mastery;
    private final Clock clock;
    private final RedisCacheClient cache;
    private final MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();

    public DashboardController(QuizAttemptMapper attempts, WrongQuestionMapper wrongQuestions, KnowledgeMasteryMapper mastery) {
        this(attempts, wrongQuestions, mastery, MasteryRetentionPolicy.DEFAULT_CLOCK);
    }

    public DashboardController(QuizAttemptMapper attempts, WrongQuestionMapper wrongQuestions,
                               KnowledgeMasteryMapper mastery, Clock clock) {
        this.attempts = attempts;
        this.wrongQuestions = wrongQuestions;
        this.mastery = mastery;
        this.clock = clock == null ? MasteryRetentionPolicy.DEFAULT_CLOCK : clock;
        this.cache = null;
    }

    @Autowired
    public DashboardController(QuizAttemptMapper attempts, WrongQuestionMapper wrongQuestions,
                               KnowledgeMasteryMapper mastery,
                               ObjectProvider<Clock> clockProvider,
                               ObjectProvider<RedisCacheClient> cacheProvider) {
        this.attempts = attempts;
        this.wrongQuestions = wrongQuestions;
        this.mastery = mastery;
        Clock providedClock = clockProvider == null ? null : clockProvider.getIfAvailable();
        this.clock = providedClock == null ? MasteryRetentionPolicy.DEFAULT_CLOCK : providedClock;
        this.cache = cacheProvider == null ? null : cacheProvider.getIfAvailable();
    }

    @GetMapping("/overview")
    public Overview overview(Authentication authentication) {
        long userId = Long.parseLong(authentication.getName());
        String catalogVer = cache == null ? "v0" : cache.currentVersion(RedisKeys.catalogVersion());
        String key = RedisKeys.dashboardOverview(userId, catalogVer);
        if (cache != null) {
            var cached = cache.get(key, Overview.class);
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        long total = attempts.countForUser(userId);
        long correct = attempts.countCorrectForUser(userId);
        List<DailyActivity> activity = attempts.activityLast7Days(userId).stream()
                .map(row -> new DailyActivity(String.valueOf(row.get("day")), ((Number) row.get("attempts")).longValue())).toList();

        long rawMasteryAvg = Math.round(mastery.averageForUser(userId));
        double peakMasteryAvg = rawMasteryAvg;
        double effectiveMasteryAvg = rawMasteryAvg;
        long daysSinceLastPractice = 0L;
        String reviewUrgency = MasteryRetentionPolicy.ReviewUrgency.FRESH.name();

        List<KnowledgeMasteryEntity> rows = mastery.selectList(
                new QueryWrapper<KnowledgeMasteryEntity>()
                        .eq("user_id", userId)
                        .inSql("knowledge_point_id",
                                "SELECT kp.id FROM knowledge_point kp JOIN course c ON c.id = kp.course_id AND c.enabled = TRUE WHERE kp.enabled = TRUE"));
        if (rows != null && !rows.isEmpty()) {
            double rawSum = 0.0;
            double peakSum = 0.0;
            double effectiveSum = 0.0;
            long minDays = Long.MAX_VALUE;
            int highestRank = 0;
            for (KnowledgeMasteryEntity row : rows) {
                MasteryRetentionPolicy.RetentionSnapshot snapshot = retentionPolicy.evaluate(row, clock);
                rawSum += snapshot.currentMastery();
                peakSum += snapshot.peakMastery();
                effectiveSum += snapshot.effectiveMastery();
                if (row.getLastStudiedAt() != null) {
                    minDays = Math.min(minDays, snapshot.daysSinceLastPractice());
                }
                int rank = switch (snapshot.reviewUrgency()) {
                    case DUE -> 2;
                    case FADING -> 1;
                    case FRESH -> 0;
                };
                highestRank = Math.max(highestRank, rank);
            }
            rawMasteryAvg = Math.round(rawSum / rows.size());
            peakMasteryAvg = MasteryRetentionPolicy.round2(peakSum / rows.size());
            effectiveMasteryAvg = MasteryRetentionPolicy.round2(effectiveSum / rows.size());
            daysSinceLastPractice = minDays == Long.MAX_VALUE ? 0L : minDays;
            reviewUrgency = highestRank == 2 ? MasteryRetentionPolicy.ReviewUrgency.DUE.name()
                    : highestRank == 1 ? MasteryRetentionPolicy.ReviewUrgency.FADING.name()
                    : MasteryRetentionPolicy.ReviewUrgency.FRESH.name();
        }

        Overview result = new Overview(rawMasteryAvg, total, wrongQuestions.countOpenForUser(userId),
                total == 0 ? 0 : Math.round(correct * 100.0 / total), activity,
                peakMasteryAvg, effectiveMasteryAvg, daysSinceLastPractice, reviewUrgency);
        if (cache != null) {
            cache.set(key, result, OVERVIEW_CACHE_TTL);
        }
        return result;
    }

    public record DailyActivity(String day, long attempts) { }

    public record Overview(long mastery, long completed, long wrongCount, long accuracy, List<DailyActivity> activity,
                           Double peakMastery, Double effectiveMastery, Long daysSinceLastPractice,
                           String reviewUrgency) {
        public Overview(long mastery, long completed, long wrongCount, long accuracy, List<DailyActivity> activity) {
            this(mastery, completed, wrongCount, accuracy, activity, (double) mastery, (double) mastery, 0L, "FRESH");
        }
    }
}
