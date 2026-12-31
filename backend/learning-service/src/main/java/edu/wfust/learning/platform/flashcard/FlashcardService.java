package edu.wfust.learning.platform.flashcard;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.checkin.CheckinService;
import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.FlashcardMapper;
import edu.wfust.learning.platform.messaging.LearningEventPublisher;
import edu.wfust.learning.platform.quiz.SpacedReviewPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class FlashcardService {
    private static final Logger log = LoggerFactory.getLogger(FlashcardService.class);
    private final FlashcardMapper mapper;
    private final ObjectMapper json;
    private final Clock clock;
    private final LearningEventPublisher eventPublisher;
    private final RedisCacheClient cache;
    private final CheckinService checkinService;
    private final SpacedReviewPolicy policy = new SpacedReviewPolicy();
    private final MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();

    public FlashcardService(FlashcardMapper mapper, ObjectMapper json, Clock clock) {
        this(mapper, json, clock, (LearningEventPublisher) null, (RedisCacheClient) null, (CheckinService) null);
    }

    FlashcardService(FlashcardMapper mapper, ObjectMapper json, Clock clock, LearningEventPublisher eventPublisher) {
        this(mapper, json, clock, eventPublisher, (RedisCacheClient) null, (CheckinService) null);
    }

    FlashcardService(FlashcardMapper mapper, ObjectMapper json, Clock clock, LearningEventPublisher eventPublisher, RedisCacheClient cache) {
        this(mapper, json, clock, eventPublisher, cache, (CheckinService) null);
    }

    FlashcardService(FlashcardMapper mapper, ObjectMapper json, Clock clock, LearningEventPublisher eventPublisher,
                     RedisCacheClient cache, CheckinService checkinService) {
        this.mapper = mapper;
        this.json = json;
        this.clock = clock;
        this.eventPublisher = eventPublisher;
        this.cache = cache;
        this.checkinService = checkinService;
    }

    public FlashcardService(FlashcardMapper mapper, ObjectMapper json, Clock clock,
                            ObjectProvider<LearningEventPublisher> publisherProvider,
                            ObjectProvider<RedisCacheClient> cacheProvider) {
        this(mapper, json, clock, publisherProvider, cacheProvider, null);
    }

    @Autowired
    public FlashcardService(FlashcardMapper mapper, ObjectMapper json, Clock clock,
                            ObjectProvider<LearningEventPublisher> publisherProvider,
                            ObjectProvider<RedisCacheClient> cacheProvider,
                            ObjectProvider<CheckinService> checkinServiceProvider) {
        this(mapper, json, clock,
                publisherProvider == null ? null : publisherProvider.getIfAvailable(),
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                checkinServiceProvider == null ? null : checkinServiceProvider.getIfAvailable());
    }

    public List<FlashcardView> list(long userId, Long courseId, boolean dueOnly) {
        LocalDateTime now = LocalDateTime.now(clock);
        return mapper.findCards(userId, courseId, null, now).stream()
            .map(row -> toView(row, now))
            .filter(card -> !dueOnly || card.due())
            .toList();
    }

    @Transactional
    public FlashcardView review(long userId, long knowledgePointId, int recallRating) {
        if (recallRating < 0 || recallRating > 3) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "回忆评分必须在 0 到 3 之间");
        }
        if (mapper.existsEnabledPoint(knowledgePointId) <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "知识点不存在或已停用");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<FlashcardMapper.FlashcardRow> prevRows = mapper.findCards(userId, null, knowledgePointId, now);
        FlashcardMapper.FlashcardRow prev = prevRows.isEmpty() ? null : prevRows.getFirst();
        int prevReviewCount = prev == null || prev.reviewCount() == null ? 0 : prev.reviewCount();
        int prevIntervalMinutes = prev == null || prev.intervalMinutes() == null ? 0 : prev.intervalMinutes();
        double elapsedDays = prev == null || prev.lastReviewedAt() == null
                ? 0.0
                : Math.max(0.0, Duration.between(prev.lastReviewedAt(), now).toMinutes() / 1440.0);

        // 基于 FSRS-DSR 动态记忆稳定性计算复习间隔（首次复习沿用 10m/1d/3d/7d 先验）
        var dsr = policy.scheduleDsr(recallRating, recallRating > 0, prevIntervalMinutes, prevReviewCount, 0, elapsedDays);
        int intervalMinutes = dsr.intervalMinutes();
        LocalDateTime nextDueAt = now.plusMinutes(intervalMinutes);
        int updated = mapper.updateState(userId, knowledgePointId, recallRating, intervalMinutes, nextDueAt, now);
        if (updated == 0) {
            try {
                mapper.insertState(userId, knowledgePointId, recallRating, intervalMinutes, nextDueAt, now);
            } catch (DuplicateKeyException ignored) {
                // 并发首次创建闪卡记录时退回更新，避免 409 唯一键冲突
                mapper.updateState(userId, knowledgePointId, recallRating, intervalMinutes, nextDueAt, now);
            }
        }
        List<String> implicitCredits = List.of();
        if (recallRating >= 2) {
            mapper.touchMasteryStudiedAt(userId, knowledgePointId, now);
            implicitCredits = propagateImplicitPrerequisiteCredits(userId, knowledgePointId, now);
        }
        if (eventPublisher != null) {
            eventPublisher.publishFlashcardReviewed(userId, knowledgePointId);
        }
        if (cache != null) {
            cache.runAfterCommit(() -> {
                cache.delete(RedisKeys.dashboardOverview(userId), RedisKeys.recommendation(userId));
                cache.bumpVersion(RedisKeys.teachingDashboardVersion());
                cache.bumpVersion(RedisKeys.userReportVersion(userId));
            });
        }
        if (checkinService != null) {
            try {
                checkinService.recordStudyQualificationAfterCommit(userId, "FLASHCARD");
            } catch (RuntimeException ex) {
                log.warn("闪卡复习签到金星钩子调用失败 userId={} knowledgePointId={}: {}", userId, knowledgePointId, ex.getMessage());
            }
        }
        List<FlashcardMapper.FlashcardRow> rows = mapper.findCards(userId, null, knowledgePointId, now);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "知识点不存在或已停用");
        }
        return toView(rows.getFirst(), now, dsr.stabilityDays(), dsr.difficulty(), implicitCredits);
    }

    @Transactional
    public FlashcardView enqueueForImmediateReview(long userId, long knowledgePointId) {
        if (mapper.existsEnabledPoint(knowledgePointId) <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "知识点不存在或已停用");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<FlashcardMapper.FlashcardRow> existing = mapper.findCards(userId, null, knowledgePointId, now);
        if (existing.isEmpty() || existing.getFirst().nextDueAt() == null) {
            try {
                mapper.insertQueuedState(userId, knowledgePointId, now);
            } catch (DuplicateKeyException ignored) {
                mapper.markDueNow(userId, knowledgePointId, now);
            }
        } else if (existing.getFirst().nextDueAt().isAfter(now)) {
            mapper.markDueNow(userId, knowledgePointId, now);
        }
        if (cache != null) {
            cache.runAfterCommit(() -> {
                cache.delete(RedisKeys.dashboardOverview(userId), RedisKeys.recommendation(userId));
                cache.bumpVersion(RedisKeys.userReportVersion(userId));
            });
        }
        List<FlashcardMapper.FlashcardRow> rows = mapper.findCards(userId, null, knowledgePointId, now);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "知识点不存在或已停用");
        }
        return toView(rows.getFirst(), now);
    }

    private FlashcardView toView(FlashcardMapper.FlashcardRow row, LocalDateTime now) {
        double stabilityDays = row.intervalMinutes() == null || row.intervalMinutes() <= 0
                ? 0.0
                : Math.round((row.intervalMinutes() / 1440.0) * 100.0) / 100.0;
        return toView(row, now, stabilityDays, null, List.of());
    }

    private FlashcardView toView(
            FlashcardMapper.FlashcardRow row,
            LocalDateTime now,
            double stabilityDays,
            Double difficulty,
            List<String> implicitCredits
    ) {
        boolean isDue = row.nextDueAt() == null || !row.nextDueAt().isAfter(now);
        double rawMastery = row.masteryScore() == null ? 0.0 : row.masteryScore().doubleValue();
        Double peakMastery = row.peakMastery() == null ? null : row.peakMastery().doubleValue();
        int reviewCount = row.reviewCount() == null ? 0 : row.reviewCount();
        int intervalMinutes = row.intervalMinutes() == null ? 0 : row.intervalMinutes();
        double effectiveMastery = retentionPolicy
                .evaluateDsr(rawMastery, peakMastery, row.lastStudiedAt(), reviewCount, intervalMinutes, clock)
                .effectiveMastery();
        return new FlashcardView(
            row.knowledgePointId(),
            row.courseId(),
            row.courseName(),
            row.chapterName(),
            row.sectionId(),
            row.sectionTitle(),
            readObjectives(row.objectivesJson()),
            row.name(),
            row.graphEntity(),
            row.summary() == null ? "" : row.summary(),
            (int) Math.round(effectiveMastery),
            row.recallRating(),
            reviewCount,
            row.intervalMinutes(),
            isDue,
            row.nextDueAt(),
            row.lastReviewedAt(),
            stabilityDays,
            difficulty,
            implicitCredits == null ? List.of() : implicitCredits
        );
    }

    /**
     * FIRe（Fractional Implicit Repetition）一跳先修隐式巩固：
     * 复习高阶知识点且回忆达标（评分 >= 2）时，按 0.35 衰减系数温和推进直接先修节点的保持时钟与临期闪卡到期时间。
     */
    private List<String> propagateImplicitPrerequisiteCredits(long userId, long knowledgePointId, LocalDateTime now) {
        String rawPrereqs = mapper.findPrerequisitesJson(knowledgePointId);
        List<Long> prereqIds = readPrerequisiteIds(rawPrereqs);
        if (prereqIds.isEmpty()) return List.of();
        List<String> credited = new ArrayList<>();
        double fireAlpha = 0.35;
        for (Long prereqId : prereqIds) {
            if (prereqId == null || prereqId == knowledgePointId) continue;
            FlashcardMapper.PrereqStateRow state = mapper.findPrereqState(userId, prereqId);
            if (state == null) continue;
            boolean touched = false;
            if (state.lastStudiedAt() != null && state.lastStudiedAt().isBefore(now)) {
                long elapsedMinutes = Math.max(0L, Duration.between(state.lastStudiedAt(), now).toMinutes());
                if (elapsedMinutes >= 60L) {
                    long creditMinutes = Math.round(elapsedMinutes * fireAlpha);
                    LocalDateTime refreshed = state.lastStudiedAt().plusMinutes(creditMinutes);
                    if (refreshed.isAfter(now)) refreshed = now;
                    mapper.touchMasteryStudiedAt(userId, prereqId, refreshed);
                    touched = true;
                }
            }
            if (state.nextDueAt() != null && !state.nextDueAt().isAfter(now.plusDays(2))) {
                int baseInterval = state.intervalMinutes() == null || state.intervalMinutes() <= 0
                        ? 1_440
                        : state.intervalMinutes();
                long extMinutes = Math.min(7L * 1_440L, Math.max(240L, Math.round(baseInterval * fireAlpha)));
                LocalDateTime baseAnchor = state.nextDueAt().isBefore(now) ? now : state.nextDueAt();
                mapper.extendDueAt(userId, prereqId, baseAnchor.plusMinutes(extMinutes), now);
                touched = true;
            }
            if (touched && state.name() != null && !state.name().isBlank()) {
                credited.add(state.name());
            }
        }
        return credited;
    }

    private List<Long> readPrerequisiteIds(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            List<Long> parsed = json.readValue(raw, new TypeReference<>() {});
            return parsed == null ? List.of() : parsed;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private List<String> readObjectives(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            List<String> parsed = json.readValue(raw, new TypeReference<>() {});
            return parsed == null ? List.of() : parsed;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    public record FlashcardView(
        Long knowledgePointId,
        Long courseId,
        String courseName,
        String chapterName,
        Long sectionId,
        String sectionTitle,
        List<String> objectives,
        String name,
        String graphEntity,
        String summary,
        int masteryScore,
        Integer recallRating,
        int reviewCount,
        Integer intervalMinutes,
        boolean due,
        LocalDateTime nextDueAt,
        LocalDateTime lastReviewedAt,
        Double stabilityDays,
        Double difficulty,
        List<String> implicitCredits
    ) {
        public FlashcardView(
            Long knowledgePointId, Long courseId, String courseName, String chapterName,
            Long sectionId, String sectionTitle, List<String> objectives, String name,
            String graphEntity, String summary, int masteryScore, Integer recallRating,
            int reviewCount, Integer intervalMinutes, boolean due,
            LocalDateTime nextDueAt, LocalDateTime lastReviewedAt
        ) {
            this(knowledgePointId, courseId, courseName, chapterName, sectionId, sectionTitle,
                    objectives, name, graphEntity, summary, masteryScore, recallRating,
                    reviewCount, intervalMinutes, due, nextDueAt, lastReviewedAt,
                    intervalMinutes == null ? 0.0 : Math.round((intervalMinutes / 1440.0) * 100.0) / 100.0,
                    null, List.of());
        }
    }
}
