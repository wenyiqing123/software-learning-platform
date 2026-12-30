package edu.wfust.learning.platform.dashboard;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.LearnerProfileType;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.TeachingDashboardMapper;
import edu.wfust.learning.platform.report.SrlProcessMiningAnalyzer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@PreAuthorize("hasRole('ADMIN')")
public class TeachingDashboardService {
    private static final Duration DASHBOARD_CACHE_TTL = Duration.ofMinutes(3);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final CourseMapper courses;
    private final TeachingDashboardMapper mapper;
    private final CognitiveDiagnosisMapper diagnosisMapper;
    private final Clock clock;
    private final RedisCacheClient cache;
    private final MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();

    public TeachingDashboardService(CourseMapper courses, TeachingDashboardMapper mapper, Clock clock) {
        this(courses, mapper, clock, (CognitiveDiagnosisMapper) null);
    }

    public TeachingDashboardService(CourseMapper courses, TeachingDashboardMapper mapper, Clock clock,
                                    CognitiveDiagnosisMapper diagnosisMapper) {
        this.courses = courses;
        this.mapper = mapper;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.diagnosisMapper = diagnosisMapper;
        this.cache = null;
    }

    @Autowired
    public TeachingDashboardService(CourseMapper courses, TeachingDashboardMapper mapper,
                                    ObjectProvider<Clock> clockProvider,
                                    ObjectProvider<CognitiveDiagnosisMapper> diagnosisMapperProvider,
                                    ObjectProvider<RedisCacheClient> cacheProvider) {
        this.courses = courses;
        this.mapper = mapper;
        Clock providedClock = clockProvider == null ? null : clockProvider.getIfAvailable();
        this.clock = providedClock == null ? Clock.systemDefaultZone() : providedClock;
        this.diagnosisMapper = diagnosisMapperProvider == null ? null : diagnosisMapperProvider.getIfAvailable();
        this.cache = cacheProvider == null ? null : cacheProvider.getIfAvailable();
    }

    public DashboardView dashboard(Integer requestedDays, Long courseId) {
        CourseEntity course = null;
        if (courseId != null) {
            course = courses.selectById(courseId);
            if (course == null || !Boolean.TRUE.equals(course.getEnabled())) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"课程不存在或已停用");
        }
        int days = requestedDays == null ? (courseId == null ? 7 : defaultDays(courseId)) : requestedDays;
        if (days < 1 || days > 30) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"看板统计范围必须在1到30天之间");

        String cacheKey = null;
        if (cache != null) {
            String globalVersion = cache.currentVersion(RedisKeys.teachingDashboardVersion());
            String version = courseId == null
                    ? globalVersion
                    : globalVersion + "_" + cache.currentVersion(RedisKeys.teachingDashboardVersion(courseId));
            cacheKey = RedisKeys.teachingDashboard(courseId, days, version);
            var cached = cache.get(cacheKey, DashboardView.class);
            if (cached.isPresent() && cached.get().srlSummary() != null) {
                return cached.get();
            }
        }

        LocalDate to=LocalDate.now(clock).plusDays(1), from=to.minusDays(days); LocalDateTime start=from.atStartOfDay(), end=to.atStartOfDay();
        var overview=mapper.overview(courseId,start,end); Map<LocalDate,ActivityBuilder> activity=new LinkedHashMap<>();
        for(int i=0;i<days;i++) activity.put(from.plusDays(i),new ActivityBuilder());
        mapper.dailyPractice(courseId,start,end).forEach(row->activity.computeIfAbsent(row.day(),ignored->new ActivityBuilder()).practice(row));
        mapper.dailyReading(courseId,start,end).forEach(row->activity.computeIfAbsent(row.day(),ignored->new ActivityBuilder()).reading(row));
        List<DailyActivity> daily=activity.entrySet().stream().map(entry->entry.getValue().view(entry.getKey())).toList();

        List<TeachingDashboardMapper.StudentMasteryRow> masteryRows = mapper.studentMasteryRows(courseId);
        double resolvedAverageMastery = round(overview.averageMastery());
        Map<Long, Double> decayedPointMastery = new LinkedHashMap<>();
        if (masteryRows != null && !masteryRows.isEmpty()) {
            double totalSum = 0.0;
            Map<Long, double[]> byPoint = new LinkedHashMap<>();
            for (var mr : masteryRows) {
                double effective = retentionPolicy.evaluate(mr.masteryScore(), mr.peakMastery(), mr.lastStudiedAt(), clock).effectiveMastery();
                totalSum += effective;
                if (mr.pointId() != null) {
                    double[] agg = byPoint.computeIfAbsent(mr.pointId(), ignored -> new double[2]);
                    agg[0] += effective;
                    agg[1] += 1.0;
                }
            }
            resolvedAverageMastery = round(totalSum / masteryRows.size());
            byPoint.forEach((pid, agg) -> decayedPointMastery.put(pid, round(agg[0] / agg[1])));
        }
        List<WeakPointView> weakPoints = mapper.weakPoints(courseId).stream()
                .map(row -> {
                    double avg = decayedPointMastery.containsKey(row.pointId())
                            ? decayedPointMastery.get(row.pointId())
                            : round(row.averageMastery());
                    return new WeakPointView(row.pointId(), row.pointName(), avg, value(row.attempts()), value(row.learners()));
                })
                .sorted(java.util.Comparator.comparingDouble(WeakPointView::averageMastery)
                        .thenComparingLong(WeakPointView::attempts)
                        .thenComparingLong(WeakPointView::pointId))
                .toList();

        DashboardView result = new DashboardView(from,to.minusDays(1),days,courseId,course==null?"全部启用课程":course.getName(),
            new OverviewView(value(overview.activeLearners()),value(overview.totalSections()),value(overview.completedReads()),value(overview.attempts()),value(overview.correct()),value(overview.openWrong()),resolvedAverageMastery),daily,
            weakPoints,
            buildDiagnosisSummary(courseId),
            buildCommonMistakes(courseId),
            buildCohortSrlSummary(courseId, start, end));
        if (cache != null && cacheKey != null) {
            cache.set(cacheKey, result, DASHBOARD_CACHE_TTL);
        }
        return result;
    }

    public MisconceptionOverlayView misconceptionOverlay(Integer requestedDays, Long courseId) {
        DashboardView dash = dashboard(requestedDays, courseId);
        Map<Long, CommonMistakeView> mistakeByPoint = new LinkedHashMap<>();
        if (dash.commonMistakes() != null) {
            for (CommonMistakeView m : dash.commonMistakes()) {
                if (m.knowledgePointId() != null) {
                    mistakeByPoint.merge(m.knowledgePointId(), m, (a, b) -> a.totalWrongCount() >= b.totalWrongCount() ? a : b);
                }
            }
        }
        List<MisconceptionOverlayNode> nodes = new ArrayList<>();
        if (dash.weakPoints() != null) {
            for (WeakPointView wp : dash.weakPoints()) {
                CommonMistakeView m = wp.pointId() == null ? null : mistakeByPoint.get(wp.pointId());
                long wrongCount = m == null ? Math.max(0L, Math.round(wp.attempts() * (1.0 - wp.averageMastery() / 100.0))) : m.totalWrongCount();
                long wrongLearners = m == null ? wp.learners() : m.wrongLearners();
                int heat = (int) Math.round(Math.min(100.0, (100.0 - wp.averageMastery()) * 0.6 + Math.min(40.0, wrongCount * 8.0)));
                List<String> actions = new ArrayList<>();
                actions.add("预填定向微课");
                actions.add("生成变式草稿题");
                if (m != null) actions.add("配置错因诊断");
                nodes.add(new MisconceptionOverlayNode(
                        wp.pointId(),
                        wp.pointName(),
                        wp.averageMastery(),
                        wrongCount,
                        wrongLearners,
                        m == null ? "薄弱待巩固" : m.commonErrorType(),
                        m == null ? "" : m.stuckTriple(),
                        heat,
                        actions
                ));
                if (nodes.size() >= 10) break;
            }
        }
        nodes.sort(java.util.Comparator.comparingInt(MisconceptionOverlayNode::heatScore).reversed());
        java.util.Set<Long> nodeIdSet = new java.util.LinkedHashSet<>();
        for (MisconceptionOverlayNode n : nodes) {
            if (n.knowledgePointId() != null) {
                nodeIdSet.add(n.knowledgePointId());
            }
        }
        List<MisconceptionOverlayEdge> edges = new ArrayList<>();
        java.util.Set<String> seenEdgeKeys = new java.util.LinkedHashSet<>();
        List<TeachingDashboardMapper.PointPrerequisiteRow> prereqRows = mapper.pointPrerequisites(courseId);
        if (prereqRows != null) {
            for (TeachingDashboardMapper.PointPrerequisiteRow row : prereqRows) {
                if (row == null || row.pointId() == null || !nodeIdSet.contains(row.pointId())) {
                    continue;
                }
                for (Long prereqId : parsePrerequisiteIds(row.prerequisitesJson())) {
                    if (prereqId != null && !prereqId.equals(row.pointId()) && nodeIdSet.contains(prereqId)) {
                        String edgeKey = prereqId + "->" + row.pointId();
                        if (seenEdgeKeys.add(edgeKey) && edges.size() < 16) {
                            edges.add(new MisconceptionOverlayEdge(prereqId, row.pointId(), "先修传导"));
                        }
                    }
                }
            }
        }
        String notice = edges.isEmpty()
                ? "仅展示匿名班级聚合热度（不含任何学生个体身份或私有笔记）；当前薄弱点之间无直接先修边，点击节点可一键联动微课或变式题工厂。"
                : "仅展示匿名班级聚合热度与真实先修传导边（不含任何学生个体身份或私有笔记），点击节点可一键联动微课或变式题工厂。";
        return new MisconceptionOverlayView(
                dash.courseId(),
                dash.courseName(),
                dash.days(),
                nodes,
                edges,
                notice
        );
    }

    private List<Long> parsePrerequisiteIds(String json) {
        if (json == null || json.isBlank() || "[]".equals(json.trim())) {
            return List.of();
        }
        try {
            var root = JSON.readTree(json);
            if (!root.isArray()) {
                return List.of();
            }
            List<Long> ids = new ArrayList<>();
            for (var item : root) {
                if (item.isIntegralNumber()) {
                    ids.add(item.asLong());
                } else if (item.isString()) {
                    String s = item.asString().trim();
                    if (s.matches("\\d+")) {
                        ids.add(Long.parseLong(s));
                    }
                }
            }
            return ids;
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private SrlProcessMiningAnalyzer.CohortSrlProcessSummary buildCohortSrlSummary(
            Long courseId, LocalDateTime start, LocalDateTime end) {
        List<TeachingDashboardMapper.CohortSrlEventRow> rows = mapper.recentStudentSrlEvents(courseId, start, end);
        if (rows == null || rows.isEmpty()) {
            return SrlProcessMiningAnalyzer.summarizeCohort(Map.of());
        }
        Map<Long, List<SrlProcessMiningAnalyzer.SrlActionEvent>> byLearner = new LinkedHashMap<>();
        for (TeachingDashboardMapper.CohortSrlEventRow row : rows) {
            if (row == null || row.userId() == null || row.occurredAt() == null) {
                continue;
            }
            byLearner.computeIfAbsent(row.userId(), k -> new ArrayList<>())
                    .add(new SrlProcessMiningAnalyzer.SrlActionEvent(row.stageCode(), row.occurredAt()));
        }
        return SrlProcessMiningAnalyzer.summarizeCohort(byLearner);
    }
    private DiagnosisSummaryView buildDiagnosisSummary(Long courseId) {
        if (diagnosisMapper == null) return new DiagnosisSummaryView(0L, 0.0, 0L, List.of());
        var gainRow = diagnosisMapper.cycleGainSummary(courseId);
        long completed = gainRow == null ? 0L : value(gainRow.completedCycles());
        double avgGain = gainRow == null || gainRow.averageGain() == null ? 0.0 : Math.round(gainRow.averageGain() * 100.0) / 100.0;
        long resolved = gainRow == null ? 0L : value(gainRow.totalResolvedWeakPoints());
        var profiles = diagnosisMapper.profileDistribution(courseId).stream()
                .map(row -> new ProfileCountView(row.profileType(), profileLabel(row.profileType()), value(row.learnerCount())))
                .toList();
        return new DiagnosisSummaryView(completed, avgGain, resolved, profiles);
    }
    private List<CommonMistakeView> buildCommonMistakes(Long courseId) {
        List<TeachingDashboardMapper.CommonMistake> rows = mapper.commonMistakes(courseId);
        if (rows == null || rows.isEmpty()) return List.of();
        return rows.stream().map(row -> new CommonMistakeView(
                row.questionId(),
                row.questionStem(),
                row.courseId(),
                row.knowledgePointId(),
                row.knowledgePointName(),
                value(row.wrongLearners()),
                value(row.totalWrongCount()),
                row.topWrongOption() == null ? "" : row.topWrongOption(),
                row.commonErrorType() == null ? "概念混淆" : row.commonErrorType(),
                row.commonRootCause() == null ? "" : row.commonRootCause(),
                extractFirstTripleLabel(row.relatedTriplesJson())
        )).toList();
    }
    private String extractFirstTripleLabel(String json) {
        if (json == null || json.isBlank() || "[]".equals(json.trim())) return "";
        try {
            List<Map<String, Object>> list = JSON.readValue(json, new TypeReference<>() { });
            if (list == null || list.isEmpty()) return "";
            Map<String, Object> first = list.getFirst();
            String s = first.get("subject") == null ? "" : String.valueOf(first.get("subject")).trim();
            String p = first.get("predicate") == null ? "" : String.valueOf(first.get("predicate")).trim();
            String o = first.get("object") == null ? "" : String.valueOf(first.get("object")).trim();
            return (!s.isBlank() && !o.isBlank()) ? (s + " → " + p + " → " + o) : "";
        } catch (RuntimeException ignored) {
            return "";
        }
    }
    private String profileLabel(String code) {
        try { return LearnerProfileType.valueOf(code).label(); }
        catch (RuntimeException ignored) { return code == null ? "未知画像" : code; }
    }
    private int defaultDays(Long courseId){Integer value=mapper.defaultDays(courseId);return value==null?7:value;}
    private long value(Long value){return value==null?0:value;}
    private double round(Double value){return value==null?0:Math.round(Math.max(0,Math.min(100,value))*100.0)/100.0;}
    private static final class ActivityBuilder {long learners,attempts,correct,reads;void practice(TeachingDashboardMapper.DailyPractice row){learners=Math.max(learners,value(row.activeLearners()));attempts+=value(row.attempts());correct+=value(row.correct());}void reading(TeachingDashboardMapper.DailyReading row){reads+=value(row.completedReads());}DailyActivity view(LocalDate day){return new DailyActivity(day,learners,attempts,correct,reads);}private long value(Long value){return value==null?0:value;}}
    public record DashboardView(
            LocalDate from,
            LocalDate to,
            int days,
            Long courseId,
            String courseName,
            OverviewView overview,
            List<DailyActivity> dailyActivity,
            List<WeakPointView> weakPoints,
            DiagnosisSummaryView diagnosisSummary,
            List<CommonMistakeView> commonMistakes,
            SrlProcessMiningAnalyzer.CohortSrlProcessSummary srlSummary
    ){
        public DashboardView(LocalDate from,LocalDate to,int days,Long courseId,String courseName,OverviewView overview,List<DailyActivity> dailyActivity,List<WeakPointView> weakPoints){
            this(from,to,days,courseId,courseName,overview,dailyActivity,weakPoints,null,List.of(),null);
        }
        public DashboardView(LocalDate from,LocalDate to,int days,Long courseId,String courseName,OverviewView overview,List<DailyActivity> dailyActivity,List<WeakPointView> weakPoints,DiagnosisSummaryView diagnosisSummary){
            this(from,to,days,courseId,courseName,overview,dailyActivity,weakPoints,diagnosisSummary,List.of(),null);
        }
        public DashboardView(LocalDate from,LocalDate to,int days,Long courseId,String courseName,OverviewView overview,List<DailyActivity> dailyActivity,List<WeakPointView> weakPoints,DiagnosisSummaryView diagnosisSummary,List<CommonMistakeView> commonMistakes){
            this(from,to,days,courseId,courseName,overview,dailyActivity,weakPoints,diagnosisSummary,commonMistakes,null);
        }
    }
    public record OverviewView(long activeLearners,long totalSections,long completedReads,long attempts,long correct,long openWrong,double averageMastery){ }
    public record DailyActivity(LocalDate date,long activeLearners,long attempts,long correct,long completedReads){ }
    public record WeakPointView(Long pointId,String pointName,double averageMastery,long attempts,long learners){ }
    public record ProfileCountView(String profileType,String profileLabel,long learnerCount){ }
    public record DiagnosisSummaryView(long completedCycles,double averageGain,long totalResolvedWeakPoints,List<ProfileCountView> profiles){ }
    public record CommonMistakeView(Long questionId,String questionStem,Long courseId,Long knowledgePointId,String knowledgePointName,long wrongLearners,long totalWrongCount,String topWrongOption,String commonErrorType,String commonRootCause,String stuckTriple){ }
    public record MisconceptionOverlayNode(Long knowledgePointId,String knowledgePointName,double averageMastery,long wrongCount,long wrongLearners,String commonErrorType,String stuckTriple,int heatScore,List<String> recommendedActions){ }
    public record MisconceptionOverlayEdge(Long sourcePointId,Long targetPointId,String relationLabel){ }
    public record MisconceptionOverlayView(Long courseId,String courseName,int days,List<MisconceptionOverlayNode> nodes,List<MisconceptionOverlayEdge> edges,String briefNotice){ }
}

