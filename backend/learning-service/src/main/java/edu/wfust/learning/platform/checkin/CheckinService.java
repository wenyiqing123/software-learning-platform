package edu.wfust.learning.platform.checkin;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.checkin.CheckinBadgeCatalog.BadgeDefinition;
import edu.wfust.learning.platform.checkin.CheckinMapper.BadgeRow;
import edu.wfust.learning.platform.checkin.CheckinMapper.LogRow;
import edu.wfust.learning.platform.checkin.CheckinMapper.ProfileRow;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinActionResponse;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinBadgeItem;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinDayItem;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinNextBadge;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinSummaryResponse;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinWeekDayItem;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 每日双轨签到领域服务：处理主动签到、实质学习金星升级、里程碑徽章判定与版本化摘要缓存。
 */
@Service
public class CheckinService {
    private static final Logger log = LoggerFactory.getLogger(CheckinService.class);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Duration SUMMARY_CACHE_TTL = Duration.ofMinutes(10);
    private static final Pattern YEAR_MONTH_PATTERN = Pattern.compile("^\\d{4}-\\d{2}$");
    private static final int MANUAL_POINTS = 5;
    private static final int QUALIFY_BONUS_POINTS = 10;
    private static final int AUTO_STUDY_TOTAL_POINTS = MANUAL_POINTS + QUALIFY_BONUS_POINTS;
    private static final int QUIZ_QUALIFY_THRESHOLD = 3;
    private static final int QUALIFY_POOL_CORE = 1;
    private static final int QUALIFY_POOL_MAX = 2;
    private static final int QUALIFY_QUEUE_CAPACITY = 256;
    private static final AtomicInteger WORKER_SEQ = new AtomicInteger(1);
    private static final Set<String> ALLOWED_REASONS = Set.of("READING", "QUIZ", "REVIEW", "FLASHCARD");
    private static final String[] WEEKDAY_LABELS = {"一", "二", "三", "四", "五", "六", "日"};

    private final CheckinMapper mapper;
    private final RedisCacheClient cache;
    private final Clock clock;
    private final TransactionTemplate txTemplate;
    private final Executor qualificationExecutor;
    private final boolean ownsExecutor;

    public CheckinService(
            CheckinMapper mapper,
            RedisCacheClient cache,
            Clock clock,
            PlatformTransactionManager txManager
    ) {
        this(mapper, cache, clock, txManager, createDefaultQualificationExecutor(), true);
    }

    CheckinService(
            CheckinMapper mapper,
            RedisCacheClient cache,
            Clock clock,
            PlatformTransactionManager txManager,
            Executor qualificationExecutor
    ) {
        this(
                mapper,
                cache,
                clock,
                txManager,
                qualificationExecutor == null ? createDefaultQualificationExecutor() : qualificationExecutor,
                qualificationExecutor == null
        );
    }

    private CheckinService(
            CheckinMapper mapper,
            RedisCacheClient cache,
            Clock clock,
            PlatformTransactionManager txManager,
            Executor qualificationExecutor,
            boolean ownsExecutor
    ) {
        this.mapper = mapper;
        this.cache = cache;
        this.clock = (clock == null ? Clock.system(SHANGHAI) : clock).withZone(SHANGHAI);
        this.txTemplate = txManager == null ? null : new TransactionTemplate(txManager);
        this.qualificationExecutor = qualificationExecutor;
        this.ownsExecutor = ownsExecutor;
    }

    @Autowired
    public CheckinService(
            CheckinMapper mapper,
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider
    ) {
        this(
                mapper,
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                clockProvider == null ? null : clockProvider.getIfAvailable(),
                txManagerProvider == null ? null : txManagerProvider.getIfAvailable()
        );
    }

    @PreDestroy
    public void shutdownQualificationExecutor() {
        if (ownsExecutor && qualificationExecutor instanceof ExecutorService executorService) {
            executorService.shutdown();
        }
    }

    public CheckinSummaryResponse getSummary(long userId, String monthOrNull) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate today = now.toLocalDate();
        YearMonth targetMonth = resolveMonth(monthOrNull, today);
        String monthStr = targetMonth.toString();
        if (cache != null && cache.isAvailable()) {
            String todayStr = today.toString();
            Duration untilMidnight = Duration.between(now, today.plusDays(1).atStartOfDay());
            if (untilMidnight.compareTo(Duration.ofSeconds(1)) <= 0) {
                return loadSummary(userId, targetMonth, today);
            }
            Duration effectiveTtl = untilMidnight.compareTo(SUMMARY_CACHE_TTL) < 0 ? untilMidnight : SUMMARY_CACHE_TTL;
            String ver = cache.currentVersion(RedisKeys.userCheckinVersion(userId));
            String key = RedisKeys.checkinSummary(userId, ver, monthStr);
            var cached = cache.get(key, CheckinSummaryResponse.class);
            if (cached.isPresent()) {
                if (todayStr.equals(cached.get().today())) {
                    return cached.get();
                }
                cache.delete(key);
            }
            return cache.getOrLoad(key, CheckinSummaryResponse.class, effectiveTtl,
                    () -> loadSummary(userId, targetMonth, today));
        }
        return loadSummary(userId, targetMonth, today);
    }

    public CheckinActionResponse checkInToday(long userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate today = now.toLocalDate();
        record TxOutcome(boolean alreadyCheckedIn, int pointsAwarded, List<CheckinBadgeItem> newlyUnlocked) { }

        TxOutcome outcome = runInTx(() -> {
            try {
                mapper.insertLog(userId, today, "MANUAL", false, null, MANUAL_POINTS, 0, now);
            } catch (DuplicateKeyException ignored) {
                return new TxOutcome(true, 0, List.of());
            }
            ProfileRow profile = lockOrInitProfile(userId, now);
            StreakUpdate streakUpdate = computeNextStreak(profile, today);
            int newTotalDays = profile.totalCheckinDays() + 1;
            int newTotalQualified = profile.totalQualifiedDays();
            int newTotalPoints = profile.totalPoints() + MANUAL_POINTS;
            mapper.updateProfile(
                    userId, newTotalPoints, newTotalDays, newTotalQualified,
                    streakUpdate.currentStreak(), streakUpdate.longestStreak(), streakUpdate.lastCheckinDate(), now
            );
            List<CheckinBadgeItem> newlyUnlocked = unlockNewBadges(
                    userId, newTotalDays, streakUpdate.longestStreak(), newTotalQualified, newTotalPoints, now
            );
            bumpVersionAfterCommit(userId);
            return new TxOutcome(false, MANUAL_POINTS, newlyUnlocked);
        });

        // 事务提交后直接读取最新数据库快照构建响应，避免命中提交前的旧版本缓存
        CheckinSummaryResponse freshSummary = loadSummary(userId, YearMonth.from(today), today);
        return new CheckinActionResponse(
                outcome.alreadyCheckedIn(),
                outcome.pointsAwarded(),
                outcome.newlyUnlocked(),
                freshSummary
        );
    }

    public void recordStudyQualificationAfterCommit(long userId, String reason) {
        if (reason == null || reason.isBlank()) {
            return;
        }
        String normalized = reason.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_REASONS.contains(normalized)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        scheduleAfterCommit(() -> {
            try {
                runInTx(() -> {
                    executeStudyQualification(userId, normalized, now);
                    return null;
                });
            } catch (RuntimeException ex) {
                log.warn("Study qualification check-in hook skipped for userId={}, reason={}: {}",
                        userId, normalized, ex.getMessage());
            }
        });
    }

    public void recordQuizAttemptQualificationAfterCommit(long userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate today = now.toLocalDate();
        LocalDateTime todayStart = today.atStartOfDay();
        LocalDateTime tomorrowStart = today.plusDays(1).atStartOfDay();
        scheduleAfterCommit(() -> {
            try {
                runInTx(() -> {
                    int count = mapper.countTodayQualifiedQuizAttempts(userId, todayStart, tomorrowStart);
                    if (count >= QUIZ_QUALIFY_THRESHOLD) {
                        executeStudyQualification(userId, "QUIZ", now);
                    }
                    return null;
                });
            } catch (RuntimeException ex) {
                log.warn("Quiz attempt qualification check-in hook skipped for userId={}: {}",
                        userId, ex.getMessage());
            }
        });
    }

    private void executeStudyQualification(long userId, String reason, LocalDateTime now) {
        LocalDate today = now.toLocalDate();
        boolean insertedAuto = false;
        try {
            mapper.insertLog(userId, today, "AUTO_STUDY", true, reason, MANUAL_POINTS, QUALIFY_BONUS_POINTS, now);
            insertedAuto = true;
        } catch (DuplicateKeyException ignored) {
            // 当日已有手动或并发写入的签到记录，退回原子条件升级更新
        }

        if (insertedAuto) {
            ProfileRow profile = lockOrInitProfile(userId, now);
            StreakUpdate streakUpdate = computeNextStreak(profile, today);
            int newTotalDays = profile.totalCheckinDays() + 1;
            int newTotalQualified = profile.totalQualifiedDays() + 1;
            int newTotalPoints = profile.totalPoints() + AUTO_STUDY_TOTAL_POINTS;
            mapper.updateProfile(
                    userId, newTotalPoints, newTotalDays, newTotalQualified,
                    streakUpdate.currentStreak(), streakUpdate.longestStreak(), streakUpdate.lastCheckinDate(), now
            );
            unlockNewBadges(userId, newTotalDays, streakUpdate.longestStreak(), newTotalQualified, newTotalPoints, now);
            bumpVersionAfterCommit(userId);
            return;
        }

        int upgraded = mapper.upgradeLogToQualified(userId, today, reason, QUALIFY_BONUS_POINTS, now);
        if (upgraded == 1) {
            ProfileRow profile = lockOrInitProfile(userId, now);
            int newTotalDays = profile.totalCheckinDays();
            int newLongest = profile.longestStreak();
            int newTotalQualified = profile.totalQualifiedDays() + 1;
            int newTotalPoints = profile.totalPoints() + QUALIFY_BONUS_POINTS;
            mapper.updateProfile(
                    userId, newTotalPoints, newTotalDays, newTotalQualified,
                    profile.currentStreak(), newLongest, profile.lastCheckinDate(), now
            );
            unlockNewBadges(userId, newTotalDays, newLongest, newTotalQualified, newTotalPoints, now);
            bumpVersionAfterCommit(userId);
        }
    }

    private CheckinSummaryResponse loadSummary(long userId, YearMonth targetMonth, LocalDate today) {
        ProfileRow profile = mapper.findProfile(userId);
        int totalPoints = profile == null ? 0 : profile.totalPoints();
        int totalCheckinDays = profile == null ? 0 : profile.totalCheckinDays();
        int totalQualifiedDays = profile == null ? 0 : profile.totalQualifiedDays();
        int longestStreak = profile == null ? 0 : profile.longestStreak();
        LocalDate lastCheckinDate = profile == null ? null : profile.lastCheckinDate();

        int effectiveCurrentStreak;
        boolean streakAtRisk;
        if (profile != null && today.equals(lastCheckinDate)) {
            effectiveCurrentStreak = profile.currentStreak();
            streakAtRisk = false;
        } else if (profile != null && today.minusDays(1).equals(lastCheckinDate)) {
            effectiveCurrentStreak = profile.currentStreak();
            streakAtRisk = true;
        } else {
            effectiveCurrentStreak = 0;
            streakAtRisk = false;
        }

        LocalDate monthStart = targetMonth.atDay(1);
        LocalDate monthEnd = targetMonth.atEndOfMonth();
        List<LogRow> monthLogs = mapper.findLogsBetween(userId, monthStart, monthEnd);
        List<CheckinDayItem> days = monthLogs.stream()
                .map(row -> new CheckinDayItem(
                        row.checkinDate().toString(),
                        row.source(),
                        row.studyQualified(),
                        row.qualifiedReason(),
                        row.pointsEarned() + row.bonusPoints()
                ))
                .toList();

        LocalDate weekStart = today.minusDays(6);
        List<LogRow> weekLogs = (!weekStart.isBefore(monthStart) && !today.isAfter(monthEnd))
                ? monthLogs
                : mapper.findLogsBetween(userId, weekStart, today);
        Map<LocalDate, LogRow> weekByDate = new HashMap<>();
        for (LogRow row : weekLogs) {
            weekByDate.put(row.checkinDate(), row);
        }

        List<CheckinWeekDayItem> weekDays = new ArrayList<>(7);
        for (int i = 0; i < 7; i++) {
            LocalDate day = weekStart.plusDays(i);
            LogRow logRow = weekByDate.get(day);
            String label = WEEKDAY_LABELS[day.getDayOfWeek().getValue() - 1];
            weekDays.add(new CheckinWeekDayItem(
                    day.toString(),
                    label,
                    logRow != null,
                    logRow != null && logRow.studyQualified(),
                    day.equals(today)
            ));
        }

        LogRow todayLog = weekByDate.get(today);
        boolean checkedInToday = todayLog != null;
        boolean qualifiedToday = todayLog != null && todayLog.studyQualified();
        String qualifiedReason = todayLog == null ? null : todayLog.qualifiedReason();
        int todayPointsEarned = todayLog == null ? 0 : todayLog.pointsEarned() + todayLog.bonusPoints();

        List<BadgeRow> unlockedRows = mapper.findBadges(userId);
        Map<String, LocalDateTime> unlockedAtByCode = new HashMap<>();
        for (BadgeRow row : unlockedRows) {
            unlockedAtByCode.put(row.badgeCode(), row.unlockedAt());
        }

        List<CheckinBadgeItem> badges = new ArrayList<>(CheckinBadgeCatalog.all().size());
        CheckinNextBadge nextBadge = null;
        for (BadgeDefinition def : CheckinBadgeCatalog.all()) {
            LocalDateTime unlockedAt = unlockedAtByCode.get(def.code());
            boolean unlocked = unlockedAt != null;
            int progressCurrent = def.progressOf(totalCheckinDays, longestStreak, totalQualifiedDays, totalPoints);
            badges.add(new CheckinBadgeItem(
                    def.code(),
                    def.name(),
                    def.description(),
                    unlocked,
                    unlockedAt,
                    progressCurrent,
                    def.target()
            ));
            if (!unlocked && nextBadge == null) {
                nextBadge = new CheckinNextBadge(def.code(), def.name(), progressCurrent, def.target());
            }
        }

        return new CheckinSummaryResponse(
                today.toString(),
                targetMonth.toString(),
                checkedInToday,
                qualifiedToday,
                qualifiedReason,
                todayPointsEarned,
                totalPoints,
                totalCheckinDays,
                totalQualifiedDays,
                effectiveCurrentStreak,
                longestStreak,
                streakAtRisk,
                CheckinDailyTipCatalog.pick(today, userId),
                days,
                weekDays,
                badges,
                nextBadge
        );
    }

    private record StreakUpdate(int currentStreak, int longestStreak, LocalDate lastCheckinDate) { }

    private StreakUpdate computeNextStreak(ProfileRow profile, LocalDate today) {
        LocalDate lastDate = profile.lastCheckinDate();
        if (lastDate != null && lastDate.isAfter(today)) {
            // 乱序较早日期写入时不得倒退覆盖 last_checkin_date 或重置连续签到
            return new StreakUpdate(profile.currentStreak(), profile.longestStreak(), lastDate);
        }
        boolean continued = today.minusDays(1).equals(lastDate);
        int newStreak = continued ? profile.currentStreak() + 1 : 1;
        int newLongest = Math.max(profile.longestStreak(), newStreak);
        return new StreakUpdate(newStreak, newLongest, today);
    }

    private ProfileRow lockOrInitProfile(long userId, LocalDateTime now) {
        ProfileRow profile = mapper.findProfileForUpdate(userId);
        if (profile != null) {
            return profile;
        }
        try {
            mapper.insertProfile(userId, now);
        } catch (DuplicateKeyException ignored) {
            // 并发首次建档冲突时重新加锁读取已创建的记录
        }
        profile = mapper.findProfileForUpdate(userId);
        if (profile == null) {
            throw new IllegalStateException("无法初始化签到账户: userId=" + userId);
        }
        return profile;
    }

    private List<CheckinBadgeItem> unlockNewBadges(
            long userId,
            int totalCheckinDays,
            int longestStreak,
            int totalQualifiedDays,
            int totalPoints,
            LocalDateTime now
    ) {
        Set<String> existingCodes = new HashSet<>();
        for (BadgeRow row : mapper.findBadges(userId)) {
            existingCodes.add(row.badgeCode());
        }
        List<CheckinBadgeItem> newlyUnlocked = new ArrayList<>();
        for (BadgeDefinition def : CheckinBadgeCatalog.all()) {
            if (existingCodes.contains(def.code())) {
                continue;
            }
            if (!def.satisfied(totalCheckinDays, longestStreak, totalQualifiedDays, totalPoints)) {
                continue;
            }
            try {
                mapper.insertBadge(userId, def.code(), now);
                newlyUnlocked.add(new CheckinBadgeItem(
                        def.code(),
                        def.name(),
                        def.description(),
                        true,
                        now,
                        def.target(),
                        def.target()
                ));
            } catch (DuplicateKeyException ignored) {
                // 并发写入同一徽章时保持幂等
            }
        }
        return newlyUnlocked;
    }

    private YearMonth resolveMonth(String monthOrNull, LocalDate today) {
        if (monthOrNull == null || monthOrNull.isBlank()) {
            return YearMonth.from(today);
        }
        String trimmed = monthOrNull.trim();
        if (!YEAR_MONTH_PATTERN.matcher(trimmed).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "月份格式无效，请使用 YYYY-MM");
        }
        try {
            return YearMonth.parse(trimmed);
        } catch (DateTimeParseException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "月份格式无效，请使用 YYYY-MM");
        }
    }

    private void bumpVersionAfterCommit(long userId) {
        if (cache == null) {
            return;
        }
        cache.runAfterCommit(() -> cache.bumpVersion(RedisKeys.userCheckinVersion(userId)));
    }

    private void scheduleAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    // 投递至独立有界工作线程，确保完全脱离外层 ThreadLocal ConnectionHolder
                    try {
                        qualificationExecutor.execute(action);
                    } catch (RuntimeException ex) {
                        log.warn("Failed to submit study qualification task to worker pool: {}", ex.getMessage());
                    }
                }
            });
            return;
        }
        action.run();
    }

    private static ExecutorService createDefaultQualificationExecutor() {
        return new ThreadPoolExecutor(
                QUALIFY_POOL_CORE,
                QUALIFY_POOL_MAX,
                60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(QUALIFY_QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "checkin-qualify-" + WORKER_SEQ.getAndIncrement());
                    thread.setDaemon(true);
                    return thread;
                },
                (task, executor) -> log.warn("Study qualification check-in queue full; task dropped")
        );
    }

    private <T> T runInTx(Supplier<T> action) {
        if (txTemplate == null) {
            return action.get();
        }
        return txTemplate.execute(status -> action.get());
    }
}
