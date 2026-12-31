package edu.wfust.learning.platform.checkin;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.LearningServiceApplication;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinActionResponse;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinBadgeItem;
import edu.wfust.learning.platform.checkin.CheckinModels.CheckinSummaryResponse;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 覆盖每日双轨签到服务核心业务规则、并发幂等兜底、徽章解锁、跨午夜时区边界、
 * 实质学习 afterCommit 独立短事务隔离与版本化 Redis 缓存一致性。
 */
class CheckinServiceTest {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private JdbcDataSource dataSource;
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager txManager;
    private SqlSessionFactory sqlSessionFactory;
    private CheckinMapper mapper;
    private Map<String, String> redisStore;
    private Map<String, Duration> redisTtls;
    private RedisCacheClient cache;
    private MutableClock clock;
    private ExecutorService workerPool;
    private List<CompletableFuture<Void>> pendingTasks;
    private Executor trackingExecutor;
    private CheckinService service;

    @BeforeEach
    void setUp() throws Exception {
        String dbName = "checkin_svc_" + UUID.randomUUID().toString().replace("-", "");
        dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + dbName
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                CREATE TABLE sys_user (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    username VARCHAR(60) NOT NULL,
                    display_name VARCHAR(80) NOT NULL
                )""");
        jdbc.execute("""
                CREATE TABLE course (
                    id BIGINT NOT NULL PRIMARY KEY,
                    name VARCHAR(120) NOT NULL,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                )""");
        jdbc.execute("""
                CREATE TABLE quiz_question (
                    id BIGINT NOT NULL PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    stem VARCHAR(500) NOT NULL,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                )""");
        jdbc.execute("""
                CREATE TABLE quiz_attempt (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    question_id BIGINT NOT NULL,
                    is_correct BOOLEAN NOT NULL DEFAULT TRUE,
                    submitted_at TIMESTAMP(6) NOT NULL
                )""");
        jdbc.update("INSERT INTO sys_user (id, username, display_name) VALUES (7, 'stu7', '测试学生')");
        jdbc.update("INSERT INTO sys_user (id, username, display_name) VALUES (8, 'stu8', '另一学生')");
        jdbc.update("INSERT INTO course (id, name, enabled) VALUES (1, '软件工程', TRUE), (2, '停用课程', FALSE)");
        jdbc.update("INSERT INTO quiz_question (id, course_id, stem, enabled) VALUES "
                + "(11, 1, '启用题目1', TRUE), (12, 1, '停用题目', FALSE), (21, 2, '停用课程题目', TRUE)");

        new ResourceDatabasePopulator(false, false, StandardCharsets.UTF_8.name(),
                new ClassPathResource("db/migration/V25__user_checkin_and_badges.sql"))
                .execute(dataSource);

        MybatisConfiguration mybatisConfig = new MybatisConfiguration();
        mybatisConfig.setMapUnderscoreToCamelCase(true);
        mybatisConfig.addMapper(CheckinMapper.class);
        MybatisSqlSessionFactoryBean factoryBean = new MybatisSqlSessionFactoryBean();
        factoryBean.setDataSource(dataSource);
        factoryBean.setConfiguration(mybatisConfig);
        sqlSessionFactory = factoryBean.getObject();

        txManager = new DataSourceTransactionManager(dataSource);
        // 通过 MyBatis-Spring SqlSessionTemplate 获取线程/事务绑定的 Mapper 代理
        var sqlSessionTemplate = new org.mybatis.spring.SqlSessionTemplate(sqlSessionFactory);
        mapper = sqlSessionTemplate.getMapper(CheckinMapper.class);

        redisStore = new ConcurrentHashMap<>();
        redisTtls = new ConcurrentHashMap<>();
        cache = createInMemoryRedisCache(redisStore, redisTtls);
        clock = new MutableClock(Instant.parse("2026-12-31T02:00:00Z"), SHANGHAI);
        workerPool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "test-checkin-worker");
            t.setDaemon(true);
            return t;
        });
        pendingTasks = new CopyOnWriteArrayList<>();
        trackingExecutor = task -> pendingTasks.add(CompletableFuture.runAsync(task, workerPool));
        service = new CheckinService(mapper, cache, clock, txManager, trackingExecutor);
    }

    @AfterEach
    void tearDown() {
        if (workerPool != null) {
            workerPool.shutdownNow();
        }
    }

    @Test
    void manualCheckinAwardsFivePointsAndDuplicateCheckinIsIdempotent() {
        CheckinActionResponse first = service.checkInToday(7L);

        assertThat(first.alreadyCheckedIn()).isFalse();
        assertThat(first.pointsAwarded()).isEqualTo(5);
        assertThat(first.newlyUnlockedBadges()).extracting(CheckinBadgeItem::code)
                .containsExactly("FIRST_CHECKIN");
        assertThat(first.summary().checkedInToday()).isTrue();
        assertThat(first.summary().qualifiedToday()).isFalse();
        assertThat(first.summary().qualifiedReason()).isNull();
        assertThat(first.summary().todayPointsEarned()).isEqualTo(5);
        assertThat(first.summary().totalPoints()).isEqualTo(5);
        assertThat(first.summary().totalCheckinDays()).isEqualTo(1);
        assertThat(first.summary().totalQualifiedDays()).isEqualTo(0);
        assertThat(first.summary().currentStreak()).isEqualTo(1);
        assertThat(first.summary().longestStreak()).isEqualTo(1);
        assertThat(first.summary().streakAtRisk()).isFalse();

        CheckinActionResponse second = service.checkInToday(7L);
        assertThat(second.alreadyCheckedIn()).isTrue();
        assertThat(second.pointsAwarded()).isZero();
        assertThat(second.newlyUnlockedBadges()).isEmpty();
        assertThat(second.summary().totalPoints()).isEqualTo(5);
        assertThat(second.summary().totalCheckinDays()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_checkin_log WHERE user_id = 7", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void manualThenReadingUpgradesOnceAndIgnoresSubsequentTriggers() {
        service.checkInToday(7L);
        service.recordStudyQualificationAfterCommit(7L, "READING");
        service.recordStudyQualificationAfterCommit(7L, "FLASHCARD");
        service.recordStudyQualificationAfterCommit(7L, "UNKNOWN");

        CheckinSummaryResponse summary = service.getSummary(7L, null);
        assertThat(summary.checkedInToday()).isTrue();
        assertThat(summary.qualifiedToday()).isTrue();
        assertThat(summary.qualifiedReason()).isEqualTo("READING");
        assertThat(summary.todayPointsEarned()).isEqualTo(15);
        assertThat(summary.totalPoints()).isEqualTo(15);
        assertThat(summary.totalCheckinDays()).isEqualTo(1);
        assertThat(summary.totalQualifiedDays()).isEqualTo(1);
        assertThat(summary.days()).singleElement().satisfies(day -> {
            assertThat(day.source()).isEqualTo("MANUAL");
            assertThat(day.studyQualified()).isTrue();
            assertThat(day.qualifiedReason()).isEqualTo("READING");
            assertThat(day.pointsEarned()).isEqualTo(15);
        });
    }

    @Test
    void directAutoStudyWithoutManualCheckinInsertsFifteenPoints() {
        service.recordStudyQualificationAfterCommit(7L, "FLASHCARD");

        CheckinSummaryResponse summary = service.getSummary(7L, null);
        assertThat(summary.checkedInToday()).isTrue();
        assertThat(summary.qualifiedToday()).isTrue();
        assertThat(summary.qualifiedReason()).isEqualTo("FLASHCARD");
        assertThat(summary.todayPointsEarned()).isEqualTo(15);
        assertThat(summary.totalPoints()).isEqualTo(15);
        assertThat(summary.totalCheckinDays()).isEqualTo(1);
        assertThat(summary.totalQualifiedDays()).isEqualTo(1);
        assertThat(summary.currentStreak()).isEqualTo(1);
        assertThat(summary.badges()).filteredOn(CheckinBadgeItem::unlocked)
                .extracting(CheckinBadgeItem::code)
                .containsExactly("FIRST_CHECKIN");
        assertThat(summary.days()).singleElement().satisfies(day -> {
            assertThat(day.source()).isEqualTo("AUTO_STUDY");
            assertThat(day.studyQualified()).isTrue();
            assertThat(day.qualifiedReason()).isEqualTo("FLASHCARD");
            assertThat(day.pointsEarned()).isEqualTo(15);
        });
    }

    @Test
    void concurrentDuplicateInsertOnAutoStudyFallsBackToConditionalUpdate() {
        CheckinMapper mockMapper = mock(CheckinMapper.class);
        LocalDate today = LocalDate.of(2026, 12, 31);
        AtomicInteger updateCalls = new AtomicInteger();

        // 模拟并发手动签到已抢先插入当日 MANUAL 行，导致 AUTO_STUDY 插入抛出 DuplicateKeyException
        when(mockMapper.insertLog(any(Long.class), any(LocalDate.class), anyString(),
                any(Boolean.class), anyString(), any(Integer.class), any(Integer.class), any(LocalDateTime.class)))
                .thenThrow(new DuplicateKeyException("uk_user_checkin_date"));
        when(mockMapper.upgradeLogToQualified(any(Long.class), any(LocalDate.class), anyString(),
                any(Integer.class), any(LocalDateTime.class)))
                .thenAnswer(inv -> updateCalls.incrementAndGet() == 1 ? 1 : 0);
        when(mockMapper.findProfileForUpdate(7L))
                .thenReturn(new CheckinMapper.ProfileRow(7L, 5, 1, 0, 1, 1, today));
        when(mockMapper.findBadges(7L)).thenReturn(List.of());

        CheckinService unitService = new CheckinService(mockMapper, cache, clock, null, trackingExecutor);
        unitService.recordStudyQualificationAfterCommit(7L, "REVIEW");
        unitService.recordStudyQualificationAfterCommit(7L, "REVIEW");

        assertThat(updateCalls.get()).isEqualTo(2);
        // 仅第一次 upgradeLogToQualified 返回 1 时才更新 profile 累计积分与金星天数
        org.mockito.Mockito.verify(mockMapper, org.mockito.Mockito.times(2))
                .upgradeLogToQualified(7L, today, "REVIEW", 10, LocalDateTime.of(2026, 12, 31, 10, 0));
        org.mockito.Mockito.verify(mockMapper, org.mockito.Mockito.times(1))
                .updateProfile(7L, 15, 1, 1, 1, 1, today, LocalDateTime.of(2026, 12, 31, 10, 0));
    }

    @Test
    void quizAttemptQualificationRequiresThreeEnabledAttemptsToday() {
        LocalDateTime todayMorning = LocalDateTime.of(2026, 12, 31, 9, 0);
        LocalDateTime yesterdayNight = LocalDateTime.of(2026, 12, 30, 23, 59, 59);

        // 昨天 1 题 + 停用题目 1 题 + 停用课程 1 题 + 当天启用 2 题 -> 有效仅 2 题，不触发
        insertAttempt(7L, 11L, yesterdayNight);
        insertAttempt(7L, 12L, todayMorning);
        insertAttempt(7L, 21L, todayMorning);
        insertAttempt(7L, 11L, todayMorning);
        insertAttempt(7L, 11L, todayMorning.plusMinutes(5));

        service.recordQuizAttemptQualificationAfterCommit(7L);
        assertThat(service.getSummary(7L, null).checkedInToday()).isFalse();

        // 补满第 3 条当天启用题目提交 -> 触发 QUIZ 金星
        insertAttempt(7L, 11L, todayMorning.plusMinutes(10));
        service.recordQuizAttemptQualificationAfterCommit(7L);

        CheckinSummaryResponse summary = service.getSummary(7L, null);
        assertThat(summary.checkedInToday()).isTrue();
        assertThat(summary.qualifiedToday()).isTrue();
        assertThat(summary.qualifiedReason()).isEqualTo("QUIZ");
        assertThat(summary.totalPoints()).isEqualTo(15);
    }

    @Test
    void unlocksAllSixBadgesAtExactThresholds() {
        // 连续 21 天自动学习（前 5 天产生 GOLDEN_5，第 10 天过 POINTS_100，第 21 天解锁 STREAK_21）
        LocalDate start = LocalDate.of(2026, 12, 11);
        for (int i = 0; i < 21; i++) {
            LocalDate day = start.plusDays(i);
            clock.setInstant(day.atTime(10, 0).atZone(SHANGHAI).toInstant());
            if (i < 5) {
                service.recordStudyQualificationAfterCommit(7L, "READING");
            } else {
                service.checkInToday(7L);
            }
            CheckinSummaryResponse s = service.getSummary(7L, null);
            List<String> unlocked = s.badges().stream()
                    .filter(CheckinBadgeItem::unlocked)
                    .map(CheckinBadgeItem::code)
                    .toList();
            if (i == 0) {
                assertThat(unlocked).containsExactly("FIRST_CHECKIN");
                assertThat(s.nextBadge().code()).isEqualTo("STREAK_3");
            } else if (i == 2) {
                assertThat(unlocked).containsExactly("FIRST_CHECKIN", "STREAK_3");
                assertThat(s.nextBadge().code()).isEqualTo("STREAK_7");
            } else if (i == 4) {
                assertThat(unlocked).containsExactly("FIRST_CHECKIN", "STREAK_3", "GOLDEN_5");
                assertThat(s.totalPoints()).isEqualTo(75);
                assertThat(s.nextBadge().code()).isEqualTo("STREAK_7");
            } else if (i == 6) {
                assertThat(unlocked).containsExactly("FIRST_CHECKIN", "STREAK_3", "STREAK_7", "GOLDEN_5");
                assertThat(s.totalPoints()).isEqualTo(85);
            } else if (i == 9) {
                // 5*15 + 5*5 = 100 分，恰好解锁 POINTS_100
                assertThat(s.totalPoints()).isEqualTo(100);
                assertThat(unlocked).containsExactly("FIRST_CHECKIN", "STREAK_3", "STREAK_7", "GOLDEN_5", "POINTS_100");
                assertThat(s.nextBadge().code()).isEqualTo("STREAK_21");
            } else if (i == 20) {
                assertThat(unlocked).containsExactly(
                        "FIRST_CHECKIN", "STREAK_3", "STREAK_7", "STREAK_21", "GOLDEN_5", "POINTS_100");
                assertThat(s.nextBadge()).isNull();
                assertThat(s.longestStreak()).isEqualTo(21);
                assertThat(s.currentStreak()).isEqualTo(21);
                assertThat(s.totalCheckinDays()).isEqualTo(21);
                assertThat(s.totalQualifiedDays()).isEqualTo(5);
                assertThat(s.totalPoints()).isEqualTo(155);
            }
        }

        // 校验全部 6 枚徽章名称与描述精确无误
        CheckinSummaryResponse finalSummary = service.getSummary(7L, null);
        assertThat(finalSummary.badges()).extracting(CheckinBadgeItem::name)
                .containsExactly("初启知序", "三日成习", "七日坚守", "廿一养成", "星光求知", "百学积微");
        assertThat(finalSummary.badges()).extracting(CheckinBadgeItem::description)
                .containsExactly(
                        "完成首次每日签到",
                        "最长连续签到达到 3 天",
                        "最长连续签到达到 7 天",
                        "最长连续签到达到 21 天",
                        "累计金星学习日达到 5 天",
                        "累计签到积分达到 100 分");
    }

    @Test
    void respectsShanghaiMidnightBoundaryAndStreakAtRiskDisplay() {
        // 2026-12-30T23:59+08:00 签到
        clock.setInstant(Instant.parse("2026-12-30T15:59:00Z"));
        service.checkInToday(7L);
        assertThat(service.getSummary(7L, null).today()).isEqualTo("2026-12-30");

        // 2 分钟后 2026-12-31T00:01+08:00（UTC 仍为 2026-12-30T16:01Z） -> 进入次日，保签提示亮起
        clock.setInstant(Instant.parse("2026-12-30T16:01:00Z"));
        CheckinSummaryResponse nextDay = service.getSummary(7L, null);
        assertThat(nextDay.today()).isEqualTo("2026-12-31");
        assertThat(nextDay.checkedInToday()).isFalse();
        assertThat(nextDay.currentStreak()).isEqualTo(1);
        assertThat(nextDay.streakAtRisk()).isTrue();
        assertThat(nextDay.weekDays()).hasSize(7);
        assertThat(nextDay.weekDays().getLast().date()).isEqualTo("2026-12-31");
        assertThat(nextDay.weekDays().getLast().isToday()).isTrue();
        assertThat(nextDay.weekDays().get(5).date()).isEqualTo("2026-12-30");
        assertThat(nextDay.weekDays().get(5).checkedIn()).isTrue();

        // 断签一天后（2026-12-31 -> 2027-01-01）连签归零且不再提示保签
        clock.setInstant(Instant.parse("2027-01-01T01:00:00Z"));
        CheckinSummaryResponse broken = service.getSummary(7L, null);
        assertThat(broken.today()).isEqualTo("2027-01-01");
        assertThat(broken.currentStreak()).isZero();
        assertThat(broken.longestStreak()).isEqualTo(1);
        assertThat(broken.streakAtRisk()).isFalse();
    }

    @Test
    void historicalMonthSummaryRefreshesAfterTodayCheckinBumpsVersionKey() {
        clock.setInstant(Instant.parse("2026-12-31T02:00:00Z"));

        // 预先缓存历史月份 2026-11
        CheckinSummaryResponse before = service.getSummary(7L, "2026-11");
        assertThat(before.month()).isEqualTo("2026-11");
        assertThat(before.totalPoints()).isZero();
        assertThat(before.currentStreak()).isZero();
        assertThat(before.checkedInToday()).isFalse();

        String initialSummaryKey = RedisKeys.checkinSummary(7L, "v0", "2026-11");
        assertThat(redisStore).containsKey(initialSummaryKey);

        // 当日签到递增版本键
        service.checkInToday(7L);
        String newVersion = redisStore.get(RedisKeys.userCheckinVersion(7L));
        assertThat(newVersion).isNotBlank().isNotEqualTo("v0");

        // 再次查询历史月份 2026-11，应读到最新累计积分/连签/徽章与当周状态
        CheckinSummaryResponse after = service.getSummary(7L, "2026-11");
        assertThat(after.month()).isEqualTo("2026-11");
        assertThat(after.totalPoints()).isEqualTo(5);
        assertThat(after.currentStreak()).isEqualTo(1);
        assertThat(after.checkedInToday()).isTrue();
        assertThat(after.badges()).filteredOn(CheckinBadgeItem::unlocked)
                .extracting(CheckinBadgeItem::code)
                .containsExactly("FIRST_CHECKIN");
        assertThat(after.weekDays()).hasSize(7);
        assertThat(after.weekDays().getLast().checkedIn()).isTrue();
        assertThat(redisStore).containsKey(RedisKeys.checkinSummary(7L, newVersion, "2026-11"));
    }

    @Test
    void truncatesSummaryCacheTtlNearMidnightAndSkipsCacheWithinOneSecond() {
        // 2026-12-31T23:59:00+08:00：距午夜仅 60s，缓存 TTL 应显著小于 10 分钟（<= 90s）
        clock.setInstant(Instant.parse("2026-12-31T15:59:00Z"));
        CheckinSummaryResponse nearMidnight = service.getSummary(7L, null);
        assertThat(nearMidnight.today()).isEqualTo("2026-12-31");
        String nearKey = RedisKeys.checkinSummary(7L, "v0", "2026-12");
        assertThat(redisStore).containsKey(nearKey);
        assertThat(redisTtls.get(nearKey)).isNotNull().isLessThanOrEqualTo(Duration.ofSeconds(90));

        // 2026-12-31T23:59:59.500+08:00：距午夜 <= 1s，跳过缓存直接回源
        clock.setInstant(Instant.parse("2026-12-31T15:59:59.500Z"));
        CheckinSummaryResponse lastMoment = service.getSummary(8L, null);
        assertThat(lastMoment.today()).isEqualTo("2026-12-31");
        String skipKey = RedisKeys.checkinSummary(8L, "v0", "2026-12");
        assertThat(redisStore).doesNotContainKey(skipKey);
        assertThat(redisTtls).doesNotContainKey(skipKey);
    }

    @Test
    void rejectsInvalidMonthFormatWithBadRequest() {
        for (String bad : List.of("2026-13", "2026-00", "2026-1", "abc", "2026-12-01")) {
            assertThatThrownBy(() -> service.getSummary(7L, bad))
                    .isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("YYYY-MM");
        }
    }

    @Test
    void dailyTipCatalogHasThirtyDeterministicChineseTips() {
        assertThat(CheckinDailyTipCatalog.allTips()).hasSize(30);
        LocalDate d = LocalDate.of(2026, 12, 31);
        String tip1 = CheckinDailyTipCatalog.pick(d, 7L);
        String tip2 = CheckinDailyTipCatalog.pick(d, 7L);
        assertThat(tip1).isNotBlank().isEqualTo(tip2).doesNotContainIgnoringCase("SM-2");
    }

    @Test
    void studyQualificationRunsAfterRealTransactionCommitWithoutBreakingOuterTransaction() {
        // 先预热缓存版本键场景
        service.getSummary(7L, null);
        String beforeVersion = redisStore.get(RedisKeys.userCheckinVersion(7L));
        assertThat(beforeVersion).isNull();

        TransactionTemplate outerTx = new TransactionTemplate(txManager);
        outerTx.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO quiz_attempt (user_id, question_id, is_correct, submitted_at) VALUES (7, 11, TRUE, ?)",
                    LocalDateTime.of(2026, 12, 31, 9, 0));
            service.recordStudyQualificationAfterCommit(7L, "READING");
            // 主事务尚未提交前不应提前写入签到表
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_checkin_log WHERE user_id = 7", Integer.class))
                    .isZero();
        });

        // 主事务提交后，等待独立工作线程完成真正独立短事务提交，并在全新 JDBC 连接上验证落盘
        awaitPendingTasks();
        try (var conn = dataSource.getConnection();
             var stmt = conn.createStatement();
             var rs = stmt.executeQuery("SELECT COUNT(*) FROM user_checkin_log WHERE user_id = 7")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getInt(1)).isEqualTo(1);
        } catch (Exception ex) {
            throw new AssertionError("Failed to verify committed check-in row on fresh connection", ex);
        }
        assertThat(redisStore.get(RedisKeys.userCheckinVersion(7L))).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quiz_attempt WHERE user_id = 7", Integer.class))
                .isEqualTo(1);
        CheckinSummaryResponse summary = service.getSummary(7L, null);
        assertThat(summary.checkedInToday()).isTrue();
        assertThat(summary.qualifiedToday()).isTrue();
        assertThat(summary.qualifiedReason()).isEqualTo("READING");
        assertThat(summary.totalPoints()).isEqualTo(15);
    }

    @Test
    void studyQualificationRollsBackCompletelyWhenProfileUpdateFailsAfterCommit() throws Exception {
        // 代理真实 MyBatis Mapper，仅在 updateProfile 时抛异常，验证独立工作线程事务完整回滚
        CheckinMapper failingProfileMapper = (CheckinMapper) Proxy.newProxyInstance(
                CheckinMapper.class.getClassLoader(),
                new Class<?>[]{CheckinMapper.class},
                (proxy, method, args) -> {
                    if ("updateProfile".equals(method.getName())) {
                        throw new RuntimeException("simulated profile update failure");
                    }
                    try {
                        return method.invoke(mapper, args);
                    } catch (InvocationTargetException ex) {
                        throw ex.getCause();
                    }
                }
        );
        CheckinService failingService = new CheckinService(failingProfileMapper, cache, clock, txManager, trackingExecutor);

        TransactionTemplate outerTx = new TransactionTemplate(txManager);
        outerTx.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO quiz_attempt (user_id, question_id, is_correct, submitted_at) VALUES (7, 11, TRUE, ?)",
                    LocalDateTime.of(2026, 12, 31, 9, 0));
            failingService.recordStudyQualificationAfterCommit(7L, "READING");
        });

        awaitPendingTasks();

        try (var conn = dataSource.getConnection(); var stmt = conn.createStatement()) {
            try (var rs = stmt.executeQuery("SELECT COUNT(*) FROM user_checkin_log WHERE user_id = 7")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
            try (var rs = stmt.executeQuery("SELECT COUNT(*) FROM user_checkin_profile WHERE user_id = 7")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
            try (var rs = stmt.executeQuery("SELECT COUNT(*) FROM quiz_attempt WHERE user_id = 7")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
        }
        assertThat(redisStore.get(RedisKeys.userCheckinVersion(7L))).isNull();
    }

    @Test
    void studyQualificationDoesNotRunWhenOuterTransactionRollsBack() {
        TransactionTemplate outerTx = new TransactionTemplate(txManager);
        assertThatThrownBy(() -> outerTx.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO quiz_attempt (user_id, question_id, is_correct, submitted_at) VALUES (7, 11, TRUE, ?)",
                    LocalDateTime.of(2026, 12, 31, 9, 0));
            service.recordStudyQualificationAfterCommit(7L, "READING");
            throw new RuntimeException("force outer rollback");
        })).isInstanceOf(RuntimeException.class);

        assertThat(pendingTasks).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quiz_attempt WHERE user_id = 7", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_checkin_log WHERE user_id = 7", Integer.class)).isZero();
    }

    @Test
    void studyQualificationExceptionIsSwallowedAndNeverRollsBackOuterTransaction() throws Exception {
        CheckinMapper failingMapper = mock(CheckinMapper.class);
        when(failingMapper.insertLog(any(Long.class), any(LocalDate.class), anyString(),
                any(Boolean.class), anyString(), any(Integer.class), any(Integer.class), any(LocalDateTime.class)))
                .thenThrow(new RuntimeException("simulated checkin db error"));

        CheckinService failingService = new CheckinService(failingMapper, cache, clock, txManager, trackingExecutor);
        TransactionTemplate outerTx = new TransactionTemplate(txManager);
        outerTx.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO quiz_attempt (user_id, question_id, is_correct, submitted_at) VALUES (7, 11, TRUE, ?)",
                    LocalDateTime.of(2026, 12, 31, 9, 0));
            failingService.recordStudyQualificationAfterCommit(7L, "REVIEW");
        });

        awaitPendingTasks();
        // 主事务已正常提交
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quiz_attempt WHERE user_id = 7", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void lockOrInitProfileThrowsWhenProfileStillMissingAfterDuplicateKey() {
        CheckinMapper brokenMapper = mock(CheckinMapper.class);
        when(brokenMapper.insertProfile(any(Long.class), any(LocalDateTime.class)))
                .thenThrow(new DuplicateKeyException("uk_user_checkin_profile"));
        when(brokenMapper.findProfileForUpdate(7L)).thenReturn(null);

        CheckinService brokenService = new CheckinService(brokenMapper, cache, clock, txManager, trackingExecutor);
        assertThatThrownBy(() -> brokenService.checkInToday(7L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("无法初始化签到账户: userId=7");
    }

    @Test
    void outOfOrderOlderDateDoesNotOverwriteLastCheckinDateOrResetStreak() {
        clock.setInstant(Instant.parse("2026-12-31T02:00:00Z"));
        LocalDate newerDate = LocalDate.of(2026, 12, 31);
        LocalDate olderDate = LocalDate.of(2026, 12, 30);

        // 先模拟最新签到记录已推进到 2026-12-31（连续 5 天），再写入较早日期 2026-12-30
        jdbc.update("""
                INSERT INTO user_checkin_profile
                    (user_id, total_points, total_checkin_days, total_qualified_days, current_streak, longest_streak, last_checkin_date)
                VALUES (7, 25, 5, 0, 5, 5, ?)""", newerDate);
        clock.setInstant(olderDate.atTime(10, 0).atZone(SHANGHAI).toInstant());

        service.recordStudyQualificationAfterCommit(7L, "READING");

        var profile = mapper.findProfile(7L);
        assertThat(profile.lastCheckinDate()).isEqualTo(newerDate);
        assertThat(profile.currentStreak()).isEqualTo(5);
        assertThat(profile.longestStreak()).isEqualTo(5);
        assertThat(profile.totalCheckinDays()).isEqualTo(6);
        assertThat(profile.totalQualifiedDays()).isEqualTo(1);
        assertThat(profile.totalPoints()).isEqualTo(40);
    }

    @Test
    void checkinMapperIsRegisteredViaLearningServiceApplicationMapperScan() {
        MapperScan scan = LearningServiceApplication.class.getAnnotation(MapperScan.class);
        assertThat(scan).isNotNull();
        assertThat(scan.basePackages()).containsExactlyInAnyOrder(
                "edu.wfust.learning.platform.mapper",
                "edu.wfust.learning.platform.auth",
                "edu.wfust.learning.platform.notes",
                "edu.wfust.learning.platform.search",
                "edu.wfust.learning.platform.checkin"
        );
        assertThat(CheckinService.class.getAnnotation(MapperScan.class)).isNull();

        try (var ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(TestScanConfig.class);
            ctx.refresh();
            CheckinService bean = ctx.getBean(CheckinService.class);
            assertThat(bean).isNotNull();
            assertThat(ctx.getBean(CheckinMapper.class)).isNotNull();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan(
            basePackageClasses = CheckinService.class,
            excludeFilters = @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = Configuration.class)
    )
    @MapperScan(
            basePackages = {
                    "edu.wfust.learning.platform.mapper",
                    "edu.wfust.learning.platform.auth",
                    "edu.wfust.learning.platform.notes",
                    "edu.wfust.learning.platform.search",
                    "edu.wfust.learning.platform.checkin"
            },
            annotationClass = Mapper.class
    )
    static class TestScanConfig {
        @Bean
        DataSource dataSource() {
            var ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:checkin_scan_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1");
            ds.setUser("sa");
            ds.setPassword("");
            return ds;
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource ds) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            var cfg = new MybatisConfiguration();
            cfg.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(cfg);
            return factory.getObject();
        }

        @Bean
        PlatformTransactionManager txManager(DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }
    }

    private void awaitPendingTasks() {
        for (CompletableFuture<Void> future : pendingTasks) {
            try {
                future.get(5, TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new AssertionError("Async study qualification task failed or timed out", ex);
            }
        }
        pendingTasks.clear();
    }

    private void insertAttempt(long userId, long questionId, LocalDateTime submittedAt) {
        jdbc.update("INSERT INTO quiz_attempt (user_id, question_id, is_correct, submitted_at) VALUES (?, ?, TRUE, ?)",
                userId, questionId, submittedAt);
    }

    @SuppressWarnings("unchecked")
    private static RedisCacheClient createInMemoryRedisCache(Map<String, String> store, Map<String, Duration> ttls) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> store.get(inv.<String>getArgument(0)));
        doAnswer(inv -> {
            store.put(inv.getArgument(0), inv.getArgument(1));
            ttls.put(inv.getArgument(0), inv.getArgument(2));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(redis.delete(anyString())).thenAnswer(inv -> {
            String k = inv.getArgument(0);
            ttls.remove(k);
            return store.remove(k) != null;
        });
        return new RedisCacheClient(redis, JsonMapper.builder().build(), true, false);
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;
        private final ZoneId zone;

        private MutableClock(Instant initial, ZoneId zone) {
            this.current = new AtomicReference<>(initial);
            this.zone = zone;
        }

        void setInstant(Instant instant) {
            this.current.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
