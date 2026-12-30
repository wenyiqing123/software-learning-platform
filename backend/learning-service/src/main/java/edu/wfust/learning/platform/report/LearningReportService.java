package edu.wfust.learning.platform.report;

import edu.wfust.learning.common.CsvSanitizer;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.LearningReportMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class LearningReportService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration REPORT_CACHE_TTL = Duration.ofMinutes(3);
    private static final Comparator<RetentionWarningView> RETENTION_RISK_ORDER = Comparator
            .comparingInt((RetentionWarningView v) -> retentionUrgencyRank(v.reviewUrgency(), v.effectiveMastery(), v.dueReviewCount()))
            .thenComparingDouble(RetentionWarningView::effectiveMastery)
            .thenComparing(Comparator.comparingLong(RetentionWarningView::dueReviewCount).reversed())
            .thenComparingLong(v -> v.pointId() == null ? Long.MAX_VALUE : v.pointId());

    private final LearningReportMapper mapper;
    private final CourseMapper courses;
    private final CognitiveDiagnosisMapper diagnosisMapper;
    private final Clock clock;
    private final MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();
    private RedisCacheClient cache;

    @Autowired(required = false)
    void setCache(RedisCacheClient cache) {
        this.cache = cache;
    }

    public LearningReportService(LearningReportMapper mapper, CourseMapper courses, Clock clock) {
        this(mapper, courses, clock, null);
    }

    @Autowired
    public LearningReportService(LearningReportMapper mapper, CourseMapper courses, Clock clock,
                                 CognitiveDiagnosisMapper diagnosisMapper) {
        this.mapper = mapper;
        this.courses = courses;
        this.clock = clock;
        this.diagnosisMapper = diagnosisMapper;
    }

    public ReportView report(long userId, int days, Long courseId) {
        if (cache != null && days >= 1 && days <= 30) {
            String userVer = cache.currentVersion(RedisKeys.userReportVersion(userId));
            String catalogVer = cache.currentVersion(RedisKeys.catalogVersion());
            String key = RedisKeys.learningReport(userId, userVer, catalogVer, courseId, days);
            var cached = cache.get(key, ReportView.class);
            if (cached.isPresent()) {
                return cached.get();
            }
            List<LearningReportMapper.KnowledgeSummary> rawKnowledge = safeList(mapper.knowledge(userId, courseId));
            ReportView computed = buildReportView(userId, days, courseId, rawKnowledge);
            cache.set(key, computed, REPORT_CACHE_TTL);
            return computed;
        }
        List<LearningReportMapper.KnowledgeSummary> rawKnowledge = safeList(mapper.knowledge(userId, courseId));
        return buildReportView(userId, days, courseId, rawKnowledge);
    }

    /**
     * 按当前登录学生实时聚合个人学习成长档案 / 考前复习讲义数据（只读、零迁移、仅返回学生个人可见信息）。
     */
    public StudyPortfolioView portfolio(long userId, int days, Long courseId) {
        if (cache != null && days >= 1 && days <= 30) {
            String userVer = cache.currentVersion(RedisKeys.userReportVersion(userId));
            String catalogVer = cache.currentVersion(RedisKeys.catalogVersion());
            String key = RedisKeys.learningPortfolio(userId, userVer, catalogVer, courseId, days);
            var cached = cache.get(key, StudyPortfolioView.class);
            if (cached.isPresent()) {
                return cached.get();
            }
            StudyPortfolioView computed = buildPortfolioView(userId, days, courseId);
            cache.set(key, computed, REPORT_CACHE_TTL);
            return computed;
        }
        return buildPortfolioView(userId, days, courseId);
    }

    private StudyPortfolioView buildPortfolioView(long userId, int days, Long courseId) {
        List<LearningReportMapper.KnowledgeSummary> rawKnowledge = safeList(mapper.knowledge(userId, courseId));
        ReportView base = buildReportView(userId, days, courseId, rawKnowledge);
        return new StudyPortfolioView(
                base.from(),
                base.to(),
                base.days(),
                base.courseId(),
                base.courseName(),
                LocalDateTime.now(clock),
                base.reading(),
                base.practice(),
                base.reviews(),
                base.plans(),
                base.diagnosisClosure(),
                base.wrongRemediation(),
                buildDiagnosisPortfolio(userId, courseId),
                buildRetentionWarnings(rawKnowledge),
                buildWrongPortfolio(userId, courseId),
                buildFeynmanPortfolio(userId, courseId),
                buildNotePortfolio(userId, courseId),
                buildBookmarkPortfolio(userId, courseId)
        );
    }

    private ReportView buildReportView(long userId, int days, Long courseId,
                                       List<LearningReportMapper.KnowledgeSummary> rawKnowledge) {
        if (days < 1 || days > 30) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "报告时间范围必须在1到30天之间");
        String courseName = "全部启用课程";
        if (courseId != null) {
            CourseEntity course = courses.selectById(courseId);
            if (course == null || !Boolean.TRUE.equals(course.getEnabled())) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "课程不存在或已停用");
            courseName = course.getName();
        }
        LocalDate toDate = LocalDate.now(clock).plusDays(1);
        LocalDate fromDate = toDate.minusDays(days);
        LocalDateTime start = fromDate.atStartOfDay(), end = toDate.atStartOfDay();
        var reading = mapper.reading(userId, courseId, start, end);
        var practice = mapper.practice(userId, courseId, start, end);
        var reviews = mapper.reviews(userId, courseId, start, end);
        var plans = mapper.plans(userId, fromDate, toDate);
        Map<LocalDate, ActivityBuilder> activity = new LinkedHashMap<>();
        for (int i=0;i<days;i++) activity.put(fromDate.plusDays(i), new ActivityBuilder());
        safeList(mapper.dailyPractice(userId, courseId, start, end)).forEach(row -> activity.computeIfAbsent(row.day(), ignored -> new ActivityBuilder()).practice(row));
        safeList(mapper.dailyReading(userId, courseId, start, end)).forEach(row -> activity.computeIfAbsent(row.day(), ignored -> new ActivityBuilder()).reading(row));
        List<DailyActivity> daily = activity.entrySet().stream().map(entry -> entry.getValue().view(entry.getKey())).toList();
        return new ReportView(fromDate, toDate.minusDays(1), days, courseId, courseName,
            reading == null ? new ReadingView(0, 0, 0) : new ReadingView(value(reading.totalSections()), value(reading.completedSections()), value(reading.completedInPeriod())),
            practiceView(practice), reviewView(reviews), planView(plans), daily,
            safeList(mapper.chapters(userId, courseId, start, end)).stream().map(row -> new ChapterView(row.chapterId(), row.chapterName(), value(row.totalSections()), value(row.completedSections()), value(row.completedInPeriod()))).toList(),
            rawKnowledge.stream().map(row -> {
                double effective = retentionPolicy.evaluate(row.mastery(), row.peakMastery(), row.lastStudiedAt(), clock).effectiveMastery();
                return new KnowledgeView(row.pointId(), row.pointName(), round(effective), value(row.attempts()), value(row.correct()), value(row.dueReviewCount()));
            }).toList(),
            buildClosure(userId, courseId),
            buildWrongRemediation(userId, courseId, start, end),
            buildSrlProcess(userId, courseId, start, end));
    }

    private SrlProcessMiningAnalyzer.SrlProcessModelView buildSrlProcess(
            long userId, Long courseId, LocalDateTime start, LocalDateTime end) {
        List<LearningReportMapper.SrlActionRow> rows = safeList(mapper.srlActionEvents(userId, courseId, start, end));
        List<SrlProcessMiningAnalyzer.SrlActionEvent> events = rows.stream()
                .filter(Objects::nonNull)
                .map(r -> new SrlProcessMiningAnalyzer.SrlActionEvent(r.stageCode(), r.occurredAt()))
                .toList();
        return SrlProcessMiningAnalyzer.analyze(events);
    }

    private DiagnosisPortfolioView buildDiagnosisPortfolio(long userId, Long courseId) {
        var row = mapper.latestDiagnosisCycle(userId, courseId);
        if (row == null) return null;
        DiagnosisModels.LearnerProfileType profileEnum = resolveProfileEnum(row.profileType());
        String profileLabel = profileEnum != null ? profileEnum.label() : safeText(row.profileType(), "综合学习型");
        String defaultSummary = profileEnum != null ? profileEnum.defaultDescription() : "基于答题记录、错因与图谱先修结构生成的阶段学习诊断。";
        String overview = defaultSummary;
        String encouragement = "";
        List<String> evidenceHighlights = List.of();
        if (row.guidanceJson() != null && !row.guidanceJson().isBlank()) {
            try {
                JsonNode root = JSON.readTree(row.guidanceJson());
                String parsedOverview = safeText(root.path("overview").asText(""), "");
                if (!parsedOverview.isBlank()) {
                    overview = parsedOverview;
                }
                encouragement = safeText(root.path("encouragement").asText(""), "");
                JsonNode highlightsNode = root.path("evidenceHighlights");
                if (highlightsNode.isArray()) {
                    List<String> parsed = new ArrayList<>();
                    for (JsonNode item : highlightsNode) {
                        String text = item == null ? "" : item.asText("").trim();
                        if (!text.isBlank()) {
                            parsed.add(text);
                            if (parsed.size() >= 5) break;
                        }
                    }
                    evidenceHighlights = List.copyOf(parsed);
                }
            } catch (RuntimeException ignored) {
                // 忽略受损历史 JSON，保留基于规则的画像默认描述
            }
        }
        return new DiagnosisPortfolioView(
                row.cycleId(),
                row.courseId(),
                safeText(row.courseName(), ""),
                safeText(row.profileType(), ""),
                profileLabel,
                safeText(row.status(), "ACTIVE"),
                row.thresholdScore() == null ? 60.0 : round(row.thresholdScore()),
                row.averageGain() == null ? null : roundNullable(row.averageGain()),
                row.resolvedWeakCount() == null ? 0 : row.resolvedWeakCount(),
                overview,
                encouragement,
                evidenceHighlights,
                row.updatedAt()
        );
    }

    private List<RetentionWarningView> buildRetentionWarnings(List<LearningReportMapper.KnowledgeSummary> rows) {
        if (rows == null || rows.isEmpty()) return List.of();
        return rows.stream()
                .map(row -> {
                    var snapshot = retentionPolicy.evaluate(row.mastery(), row.peakMastery(), row.lastStudiedAt(), clock);
                    return new RetentionWarningView(
                            row.pointId(),
                            safeText(row.pointName(), ""),
                            snapshot.currentMastery(),
                            snapshot.peakMastery(),
                            snapshot.effectiveMastery(),
                            snapshot.daysSinceLastPractice(),
                            snapshot.reviewUrgency().name(),
                            value(row.attempts()),
                            value(row.correct()),
                            value(row.dueReviewCount())
                    );
                })
                .sorted(RETENTION_RISK_ORDER)
                .toList();
    }

    private List<WrongPortfolioItemView> buildWrongPortfolio(long userId, Long courseId) {
        return safeList(mapper.wrongPortfolioItems(userId, courseId)).stream()
                .map(row -> new WrongPortfolioItemView(
                        row.wrongId(),
                        row.questionId(),
                        row.courseId(),
                        safeText(row.courseName(), ""),
                        row.pointId(),
                        safeText(row.pointName(), "未关联知识点"),
                        safeText(row.questionType(), ""),
                        safeText(row.stem(), ""),
                        row.wrongCount() == null ? 1 : row.wrongCount(),
                        safeText(row.status(), "UNMASTERED"),
                        row.lastWrongAt(),
                        safeText(row.errorType(), "待补充归因"),
                        safeText(row.rootCause(), ""),
                        safeText(row.conceptContrast(), ""),
                        extractTriples(row.relatedTriplesJson(), 3)
                ))
                .toList();
    }

    private List<FeynmanPortfolioItemView> buildFeynmanPortfolio(long userId, Long courseId) {
        return safeList(mapper.feynmanPortfolioRecords(userId, courseId)).stream()
                .map(row -> {
                    int covered = row.coveredCount() == null ? 0 : row.coveredCount();
                    int missing = row.missingCount() == null ? 0 : row.missingCount();
                    int misconception = row.misconceptionCount() == null ? 0 : row.misconceptionCount();
                    return new FeynmanPortfolioItemView(
                            row.recordId(),
                            row.pointId(),
                            safeText(row.pointName(), ""),
                            row.courseId(),
                            safeText(row.courseName(), ""),
                            covered,
                            missing,
                            misconception,
                            row.comprehensionScore() == null ? 0.0 : round(row.comprehensionScore()),
                            buildFeynmanHint(missing, misconception),
                            row.createdAt()
                    );
                })
                .toList();
    }

    private List<NotePortfolioItemView> buildNotePortfolio(long userId, Long courseId) {
        return safeList(mapper.notePortfolioItems(userId, courseId)).stream()
                .map(row -> new NotePortfolioItemView(
                        row.noteId(),
                        safeText(row.title(), "未命名笔记"),
                        safeText(row.content(), ""),
                        parseTags(row.tagsJson()),
                        row.courseId(),
                        safeText(row.courseName(), "通用笔记"),
                        row.pointId(),
                        safeText(row.targetName(), ""),
                        row.sectionId(),
                        row.updatedAt()
                ))
                .toList();
    }

    private List<BookmarkPortfolioItemView> buildBookmarkPortfolio(long userId, Long courseId) {
        List<LearningReportMapper.BookmarkPortfolioRow> combined = new ArrayList<>();
        combined.addAll(safeList(mapper.sectionBookmarkPortfolio(userId, courseId)));
        combined.addAll(safeList(mapper.pointBookmarkPortfolio(userId, courseId)));
        return combined.stream()
                .sorted(Comparator.comparing(
                        LearningReportMapper.BookmarkPortfolioRow::createdAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(24)
                .map(row -> new BookmarkPortfolioItemView(
                        safeText(row.targetType(), ""),
                        row.targetId(),
                        safeText(row.title(), ""),
                        row.courseId(),
                        safeText(row.courseName(), ""),
                        row.pointId(),
                        safeText(row.pointName(), ""),
                        safeText(row.graphEntity(), ""),
                        row.createdAt()
                ))
                .toList();
    }

    private static DiagnosisModels.LearnerProfileType resolveProfileEnum(String code) {
        if (code == null || code.isBlank()) return null;
        try {
            return DiagnosisModels.LearnerProfileType.valueOf(code.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static int retentionUrgencyRank(String urgency, double effectiveMastery, long dueReviewCount) {
        if ("DUE".equals(urgency)) return 0;
        if ("FADING".equals(urgency)) return 1;
        if (effectiveMastery < 60.0 || dueReviewCount > 0) return 2;
        return 3;
    }

    private static String buildFeynmanHint(int missing, int misconception) {
        if (misconception > 0 && missing > 0) {
            return "存在 " + misconception + " 处概念偏差与 " + missing + " 项关键概念遗漏，建议考前结合知识图谱重新梳理并二次复述。";
        }
        if (misconception > 0) {
            return "存在 " + misconception + " 处概念理解偏差，建议重点核对易混概念边界。";
        }
        if (missing > 0) {
            return "遗漏 " + missing + " 项关联关键概念，建议对照图谱补充完整表达。";
        }
        return "本次费曼复述核心要点覆盖完整，建议保持间隔主动回忆巩固。";
    }

    private static List<String> extractTriples(String json, int maxItems) {
        if (json == null || json.isBlank() || "[]".equals(json.trim())) return List.of();
        try {
            List<Map<String, Object>> list = JSON.readValue(json, new TypeReference<>() { });
            if (list == null || list.isEmpty()) return List.of();
            List<String> triples = new ArrayList<>();
            for (Map<String, Object> item : list) {
                if (item == null) continue;
                String s = item.get("subject") == null ? "" : String.valueOf(item.get("subject")).trim();
                String p = item.get("predicate") == null ? "" : String.valueOf(item.get("predicate")).trim();
                String o = item.get("object") == null ? "" : String.valueOf(item.get("object")).trim();
                if (!s.isBlank() && !o.isBlank()) {
                    triples.add(p.isBlank() ? (s + " → " + o) : (s + " → " + p + " → " + o));
                    if (triples.size() >= maxItems) break;
                }
            }
            return List.copyOf(triples);
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private static List<String> parseTags(String json) {
        if (json == null || json.isBlank() || "[]".equals(json.trim())) return List.of();
        try {
            List<String> raw = JSON.readValue(json, new TypeReference<>() { });
            if (raw == null) return List.of();
            return raw.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isBlank()).limit(10).toList();
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private static String safeText(String text, String fallback) {
        if (text == null) return fallback;
        String trimmed = text.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    private static <T> List<T> safeList(List<T> items) {
        return items == null ? List.of() : items;
    }

    private static double roundNullable(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private WrongRemediationView buildWrongRemediation(long userId, Long courseId, LocalDateTime start, LocalDateTime end) {
        var summary = mapper.wrongRemediation(userId, courseId, start, end);
        var dist = mapper.errorTypeDistribution(userId, courseId);
        long unmastered = summary == null ? 0L : value(summary.unmasteredCount());
        long masteredTotal = summary == null ? 0L : value(summary.masteredTotal());
        long verifiedCount = summary == null ? 0L : value(summary.verifiedCount());
        long periodRemediated = summary == null ? 0L : value(summary.periodRemediatedCount());
        long total = unmastered + masteredTotal;
        double rate = total == 0 ? 0.0 : Math.round(masteredTotal * 10000.0 / total) / 100.0;
        List<ErrorTypeStatView> items = dist == null ? List.of() : dist.stream()
                .map(item -> new ErrorTypeStatView(item.errorType(), value(item.count())))
                .toList();
        return new WrongRemediationView(unmastered, masteredTotal, verifiedCount, periodRemediated, rate, items);
    }

    private DiagnosisClosureView buildClosure(long userId, Long courseId) {
        if (diagnosisMapper == null) return new DiagnosisClosureView(0L, 0L, 0.0);
        var row = diagnosisMapper.studentClosureSummary(userId, courseId);
        if (row == null) return new DiagnosisClosureView(0L, 0L, 0.0);
        double gain = row.averageGain() == null ? 0.0 : Math.round(row.averageGain() * 100.0) / 100.0;
        return new DiagnosisClosureView(value(row.completedCycles()), value(row.resolvedWeakPoints()), gain);
    }

    public byte[] csv(ReportView report) {
        StringBuilder csv = new StringBuilder("\uFEFF类型,名称,掌握度,答题次数,答对次数,待复习,补充说明\n");
        csv.append(row("报告", report.courseName(), "", "", "", "", report.from()+" 至 "+report.to())).append('\n');
        for (ChapterView chapter : report.chapters()) csv.append(row("章节", chapter.chapterName(), "", chapter.completedSections()+"/"+chapter.totalSections(), "", "", "周期完成 "+chapter.completedInPeriod()+" 节")).append('\n');
        for (KnowledgeView point : report.knowledge()) csv.append(row("知识点", point.pointName(), point.mastery(), point.attempts(), point.correct(), point.dueReviewCount(), "掌握度为答题记录估算")).append('\n');
        if (report.diagnosisClosure() != null && report.diagnosisClosure().completedCycles() > 0) {
            csv.append(row("导学闭环", "学习与再诊断汇总", "", report.diagnosisClosure().completedCycles(), report.diagnosisClosure().resolvedWeakPoints(), "", "平均掌握度增益 " + report.diagnosisClosure().averageGain() + "%")).append('\n');
        }
        if (report.wrongRemediation() != null) {
            var wr = report.wrongRemediation();
            csv.append(row("错题闭环", "错题验证式消错统计", wr.remediationRate() + "%", wr.masteredTotal() + wr.unmasteredCount(), wr.verifiedCount(), wr.unmasteredCount(), "周期内消错 " + wr.periodRemediatedCount() + " 题")).append('\n');
            if (wr.errorTypeDistribution() != null) {
                for (ErrorTypeStatView stat : wr.errorTypeDistribution()) {
                    csv.append(row("错因分布", stat.errorType(), "", stat.count(), "", "", "高频错因类型统计")).append('\n');
                }
            }
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String row(Object... values) { List<String> cells=new ArrayList<>(); for(Object value:values){cells.add(CsvSanitizer.quoteAlways(value));} return String.join(",",cells); }
    private PracticeView practiceView(LearningReportMapper.PracticeSummary row){long attempts=row==null?0:value(row.attempts()),correct=row==null?0:value(row.correct());return new PracticeView(attempts,correct,attempts==0?0:Math.round(correct*10000.0/attempts)/100.0);}
    private ReviewView reviewView(LearningReportMapper.ReviewSummary row){long reviews=row==null?0:value(row.reviews()),correct=row==null?0:value(row.correct());return new ReviewView(reviews,correct,reviews==0?0:Math.round(correct*10000.0/reviews)/100.0);}
    private PlanView planView(LearningReportMapper.PlanSummary row){return row==null?new PlanView(0,0,0,0):new PlanView(value(row.totalTasks()),value(row.completedTasks()),value(row.plannedMinutes()),value(row.completedMinutes()));}
    private static long value(Long value){return value==null?0:value;}
    private static double round(Double value){return value==null?0:Math.round(Math.max(0,Math.min(100,value))*100.0)/100.0;}

    private static final class ActivityBuilder { long attempts,correct,reading; void practice(LearningReportMapper.DailyPractice row){attempts=value(row.attempts());correct=value(row.correct());} void reading(LearningReportMapper.DailyReading row){reading=value(row.completed());} DailyActivity view(LocalDate date){return new DailyActivity(date,attempts,correct,reading);} }
    public record ReportView(
            LocalDate from,
            LocalDate to,
            int days,
            Long courseId,
            String courseName,
            ReadingView reading,
            PracticeView practice,
            ReviewView reviews,
            PlanView plans,
            List<DailyActivity> dailyActivity,
            List<ChapterView> chapters,
            List<KnowledgeView> knowledge,
            DiagnosisClosureView diagnosisClosure,
            WrongRemediationView wrongRemediation,
            SrlProcessMiningAnalyzer.SrlProcessModelView srlProcess
    ) {
        public ReportView(LocalDate from, LocalDate to, int days, Long courseId, String courseName, ReadingView reading, PracticeView practice, ReviewView reviews, PlanView plans, List<DailyActivity> dailyActivity, List<ChapterView> chapters, List<KnowledgeView> knowledge) {
            this(from, to, days, courseId, courseName, reading, practice, reviews, plans, dailyActivity, chapters, knowledge, null, null, null);
        }
        public ReportView(LocalDate from, LocalDate to, int days, Long courseId, String courseName, ReadingView reading, PracticeView practice, ReviewView reviews, PlanView plans, List<DailyActivity> dailyActivity, List<ChapterView> chapters, List<KnowledgeView> knowledge, DiagnosisClosureView diagnosisClosure) {
            this(from, to, days, courseId, courseName, reading, practice, reviews, plans, dailyActivity, chapters, knowledge, diagnosisClosure, null, null);
        }
        public ReportView(LocalDate from, LocalDate to, int days, Long courseId, String courseName, ReadingView reading, PracticeView practice, ReviewView reviews, PlanView plans, List<DailyActivity> dailyActivity, List<ChapterView> chapters, List<KnowledgeView> knowledge, DiagnosisClosureView diagnosisClosure, WrongRemediationView wrongRemediation) {
            this(from, to, days, courseId, courseName, reading, practice, reviews, plans, dailyActivity, chapters, knowledge, diagnosisClosure, wrongRemediation, null);
        }
    }
    public record ErrorTypeStatView(String errorType, long count) { }
    public record WrongRemediationView(long unmasteredCount, long masteredTotal, long verifiedCount, long periodRemediatedCount, double remediationRate, List<ErrorTypeStatView> errorTypeDistribution) { }
    public record DiagnosisClosureView(long completedCycles, long resolvedWeakPoints, double averageGain) { }
    public record ReadingView(long totalSections,long completedSections,long completedInPeriod) { }
    public record PracticeView(long attempts,long correct,double accuracy) { }
    public record ReviewView(long reviews,long correct,double accuracy) { }
    public record PlanView(long totalTasks,long completedTasks,long plannedMinutes,long completedMinutes) { }
    public record DailyActivity(LocalDate date,long attempts,long correct,long readingCompleted) { }
    public record ChapterView(Long chapterId,String chapterName,long totalSections,long completedSections,long completedInPeriod) { }
    public record KnowledgeView(Long pointId,String pointName,double mastery,long attempts,long correct,long dueReviewCount) { }
    public record StudyPortfolioView(LocalDate from, LocalDate to, int days, Long courseId, String courseName,
                                     LocalDateTime generatedAt, ReadingView reading, PracticeView practice,
                                     ReviewView reviews, PlanView plans, DiagnosisClosureView diagnosisClosure,
                                     WrongRemediationView wrongRemediation, DiagnosisPortfolioView diagnosis,
                                     List<RetentionWarningView> retentionWarnings, List<WrongPortfolioItemView> wrongQuestions,
                                     List<FeynmanPortfolioItemView> feynmanRecords, List<NotePortfolioItemView> notes,
                                     List<BookmarkPortfolioItemView> bookmarks) { }
    public record DiagnosisPortfolioView(Long cycleId, Long courseId, String courseName, String profileType,
                                         String profileLabel, String status, double thresholdPercent,
                                         Double averageGain, int resolvedWeakCount, String overview,
                                         String encouragement, List<String> evidenceHighlights,
                                         LocalDateTime updatedAt) { }
    public record RetentionWarningView(Long pointId, String pointName, double currentMastery, double peakMastery,
                                       double effectiveMastery, long daysSinceLastPractice, String reviewUrgency,
                                       long attempts, long correct, long dueReviewCount) { }
    public record WrongPortfolioItemView(Long wrongId, Long questionId, Long courseId, String courseName,
                                         Long pointId, String pointName, String questionType, String stem,
                                         int wrongCount, String status, LocalDateTime lastWrongAt,
                                         String errorType, String rootCause, String conceptContrast,
                                         List<String> relatedTriples) { }
    public record FeynmanPortfolioItemView(Long recordId, Long pointId, String pointName, Long courseId,
                                           String courseName, int coveredCount, int missingCount,
                                           int misconceptionCount, double comprehensionScore,
                                           String guidanceHint, LocalDateTime createdAt) { }
    public record NotePortfolioItemView(Long noteId, String title, String content, List<String> tags, Long courseId,
                                        String courseName, Long pointId, String targetName, Long sectionId,
                                        LocalDateTime updatedAt) { }
    public record BookmarkPortfolioItemView(String targetType, Long targetId, String title, Long courseId,
                                            String courseName, Long pointId, String pointName, String graphEntity,
                                            LocalDateTime createdAt) { }
}
