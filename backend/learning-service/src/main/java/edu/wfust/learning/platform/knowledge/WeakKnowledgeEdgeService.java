package edu.wfust.learning.platform.knowledge;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.entity.QuizOptionDiagnosisEntity;
import edu.wfust.learning.platform.entity.QuizQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionAnalysisEntity;
import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.QuizOptionDiagnosisMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionAnalysisMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import edu.wfust.learning.platform.quiz.QuizService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 个人薄弱知识边诊断聚合服务：
 * 结合未掌握错题归因、14 天记忆半衰期有效保持度（< 60%）与真实 Space 3 图谱三元组，
 * 生成可在知识图谱画布虚线高亮并通过“符号完形 + 真题实证提交”双步修补点亮的待巩固边。
 */
@Service
public class WeakKnowledgeEdgeService {

    private static final int MAX_CANDIDATE_POINTS = 3;
    private static final int MAX_EDGES_PER_POINT = 2;
    private static final int MAX_TOTAL_WEAK_EDGES = 6;
    private static final List<String> FALLBACK_PREDICATE_DISTRACTORS = List.of(
            "依赖于", "包含", "定义", "特点", "作用", "目的", "组成", "步骤"
    );

    private final CourseMapper courses;
    private final KnowledgePointMapper points;
    private final KnowledgeMasteryMapper masteryMapper;
    private final WrongQuestionMapper wrongMapper;
    private final WrongQuestionAnalysisMapper analysisMapper;
    private final QuizQuestionMapper questionMapper;
    private final QuizOptionDiagnosisMapper diagnosisMapper;
    private final PythonGraphClient graphClient;
    private final RedisCacheClient cache;
    private final ObjectMapper json;
    private final Clock clock;
    private final MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();

    public WeakKnowledgeEdgeService(
            CourseMapper courses,
            KnowledgePointMapper points,
            KnowledgeMasteryMapper masteryMapper,
            WrongQuestionMapper wrongMapper,
            WrongQuestionAnalysisMapper analysisMapper,
            QuizQuestionMapper questionMapper,
            QuizOptionDiagnosisMapper diagnosisMapper,
            PythonGraphClient graphClient,
            RedisCacheClient cache,
            ObjectMapper json,
            Clock clock
    ) {
        this.courses = courses;
        this.points = points;
        this.masteryMapper = masteryMapper;
        this.wrongMapper = wrongMapper;
        this.analysisMapper = analysisMapper;
        this.questionMapper = questionMapper;
        this.diagnosisMapper = diagnosisMapper;
        this.graphClient = graphClient;
        this.cache = cache;
        this.json = json;
        this.clock = clock == null ? MasteryRetentionPolicy.DEFAULT_CLOCK : clock;
    }

    @Autowired
    public WeakKnowledgeEdgeService(
            CourseMapper courses,
            KnowledgePointMapper points,
            KnowledgeMasteryMapper masteryMapper,
            WrongQuestionMapper wrongMapper,
            WrongQuestionAnalysisMapper analysisMapper,
            QuizQuestionMapper questionMapper,
            QuizOptionDiagnosisMapper diagnosisMapper,
            PythonGraphClient graphClient,
            ObjectMapper json,
            Clock clock,
            ObjectProvider<RedisCacheClient> cacheProvider
    ) {
        this(
                courses,
                points,
                masteryMapper,
                wrongMapper,
                analysisMapper,
                questionMapper,
                diagnosisMapper,
                graphClient,
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                json,
                clock
        );
    }

    public WeakEdgesResponse findWeakEdges(long userId, Long courseId, String entity) {
        String focusEntity = entity == null ? "" : entity.trim();

        QueryWrapper<CourseEntity> courseQuery = new QueryWrapper<CourseEntity>().eq("enabled", true);
        if (courseId != null) {
            courseQuery.eq("id", courseId);
        }
        List<CourseEntity> enabledCourses = courses.selectList(courseQuery);
        if (enabledCourses.isEmpty()) {
            return new WeakEdgesResponse(focusEntity, 0, List.of());
        }
        Set<Long> enabledCourseIds = enabledCourses.stream()
                .map(CourseEntity::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        List<KnowledgePointEntity> allPoints = points.selectList(
                new QueryWrapper<KnowledgePointEntity>()
                        .eq("enabled", true)
                        .in("course_id", enabledCourseIds)
        );
        if (allPoints.isEmpty()) {
            return new WeakEdgesResponse(focusEntity, 0, List.of());
        }

        // 若未显式传 courseId 但传了 entity，优先聚焦该 entity 所属课程以保持画布语义内聚
        Long resolvedCourseId = courseId;
        if (resolvedCourseId == null && !focusEntity.isEmpty()) {
            for (KnowledgePointEntity kp : allPoints) {
                if (matchesEntity(kp, focusEntity)) {
                    resolvedCourseId = kp.getCourseId();
                    break;
                }
            }
        }
        final Long scopedCourseId = resolvedCourseId;
        List<KnowledgePointEntity> scopedPoints = scopedCourseId == null
                ? allPoints
                : allPoints.stream().filter(kp -> Objects.equals(kp.getCourseId(), scopedCourseId)).toList();

        List<QuizQuestionEntity> enabledQuestions = questionMapper.selectList(
                new QueryWrapper<QuizQuestionEntity>()
                        .eq("enabled", true)
                        .in("course_id", enabledCourseIds)
                        .orderByAsc("id")
        );
        Map<Long, QuizQuestionEntity> questionById = new HashMap<>();
        Map<Long, List<QuizQuestionEntity>> questionsByKp = new HashMap<>();
        for (QuizQuestionEntity q : enabledQuestions) {
            questionById.put(q.getId(), q);
            if (q.getKnowledgePointId() != null) {
                questionsByKp.computeIfAbsent(q.getKnowledgePointId(), k -> new ArrayList<>()).add(q);
            }
        }

        Map<Long, KnowledgeMasteryEntity> masteryByKp = new HashMap<>();
        for (KnowledgeMasteryEntity m : masteryMapper.selectList(
                new QueryWrapper<KnowledgeMasteryEntity>().eq("user_id", userId))) {
            if (m.getKnowledgePointId() != null) {
                masteryByKp.put(m.getKnowledgePointId(), m);
            }
        }

        List<WrongQuestionEntity> openWrongs = wrongMapper.selectList(
                new QueryWrapper<WrongQuestionEntity>()
                        .eq("user_id", userId)
                        .ne("status", "MASTERED")
                        .orderByDesc("wrong_count")
                        .orderByDesc("last_wrong_at")
        );
        Map<Long, WrongQuestionEntity> topWrongByKp = new LinkedHashMap<>();
        for (WrongQuestionEntity w : openWrongs) {
            QuizQuestionEntity q = questionById.get(w.getQuestionId());
            if (q != null && q.getKnowledgePointId() != null) {
                topWrongByKp.putIfAbsent(q.getKnowledgePointId(), w);
            }
        }

        List<CandidatePoint> candidates = new ArrayList<>();
        for (KnowledgePointEntity kp : scopedPoints) {
            List<QuizQuestionEntity> kpQuestions = questionsByKp.getOrDefault(kp.getId(), List.of());
            if (kpQuestions.isEmpty()) {
                continue;
            }
            MasteryRetentionPolicy.RetentionSnapshot snap = retentionPolicy.evaluate(masteryByKp.get(kp.getId()), clock);
            WrongQuestionEntity openWrong = topWrongByKp.get(kp.getId());
            boolean isWeakRetention = snap.effectiveMastery() < MasteryRetentionPolicy.MASTERED_THRESHOLD;
            if (openWrong == null && !isWeakRetention) {
                continue;
            }

            double priority = openWrong != null
                    ? 120.0 + (openWrong.getWrongCount() == null ? 1 : openWrong.getWrongCount()) * 10.0
                    : (60.0 - snap.effectiveMastery());
            if (!focusEntity.isEmpty() && matchesEntity(kp, focusEntity)) {
                priority += 200.0;
            }
            candidates.add(new CandidatePoint(kp, snap, openWrong, kpQuestions, priority));
        }

        candidates.sort(Comparator.comparingDouble(CandidatePoint::priority).reversed()
                .thenComparing(c -> c.kp().getId()));

        List<CandidatePoint> selectedCandidates = candidates.stream()
                .limit(MAX_CANDIDATE_POINTS)
                .toList();
        if (selectedCandidates.isEmpty()) {
            return new WeakEdgesResponse(focusEntity, 0, List.of());
        }

        List<WeakEdgeItem> out = new ArrayList<>();
        Set<String> seenEdgeKeys = new LinkedHashSet<>();

        for (CandidatePoint cand : selectedCandidates) {
            if (out.size() >= MAX_TOTAL_WEAK_EDGES) {
                break;
            }
            KnowledgePointEntity kp = cand.kp();
            String graphKey = (kp.getGraphEntity() != null && !kp.getGraphEntity().isBlank())
                    ? kp.getGraphEntity().trim()
                    : kp.getName().trim();

            List<PythonGraphClient.Triple> realTriples = retrieveRealTriples(graphKey);
            if (realTriples.isEmpty()) {
                continue;
            }

            WrongQuestionAnalysisEntity analysis = (cand.openWrong() != null && analysisMapper != null)
                    ? analysisMapper.findLatestByUserQuestion(userId, cand.openWrong().getQuestionId())
                    : null;
            Set<String> analyzedTripleKeys = extractAnalyzedTripleKeys(analysis);

            List<PythonGraphClient.Triple> orderedTriples = new ArrayList<>(realTriples);
            orderedTriples.sort(Comparator
                    .comparingInt((PythonGraphClient.Triple t) -> analyzedTripleKeys.contains(edgeKey(t.subject(), t.predicate(), t.object())) ? 0 : 1)
                    .thenComparing(Comparator.comparingDouble(PythonGraphClient.Triple::score).reversed()));

            List<String> poolPredicates = orderedTriples.stream()
                    .map(PythonGraphClient.Triple::predicate)
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .distinct()
                    .toList();

            QuizQuestionEntity verifyEntity = pickVerificationQuestion(cand);
            QuizService.QuestionView verifyView = toSafeQuestionView(verifyEntity, kp);
            String sourceKind = cand.openWrong() != null ? "WRONG_QUESTION" : "LOW_RETENTION";
            String remediationMode = cand.openWrong() != null ? "WRONG_REMEDIATION" : "MASTERY_BOOST";
            long sourceQId = cand.openWrong() != null ? cand.openWrong().getQuestionId() : verifyEntity.getId();
            String reasonHint = buildReasonHint(cand, analysis);

            int addedForKp = 0;
            for (PythonGraphClient.Triple triple : orderedTriples) {
                String eKey = edgeKey(triple.subject(), triple.predicate(), triple.object());
                if (!seenEdgeKeys.add(eKey)) {
                    continue;
                }
                List<String> clozeOptions = buildClozeOptions(triple.subject(), triple.predicate(), triple.object(), poolPredicates);
                out.add(new WeakEdgeItem(
                        "weak-" + kp.getId() + "-" + (out.size() + 1),
                        kp.getCourseId(),
                        kp.getId(),
                        kp.getName(),
                        triple.subject(),
                        triple.predicate(),
                        triple.object(),
                        Double.isFinite(triple.score()) ? triple.score() : 0.85,
                        sourceKind,
                        remediationMode,
                        cand.snapshot().effectiveMastery(),
                        reasonHint,
                        "PREDICATE",
                        clozeOptions,
                        sourceQId,
                        verifyView
                ));
                addedForKp++;
                if (addedForKp >= MAX_EDGES_PER_POINT || out.size() >= MAX_TOTAL_WEAK_EDGES) {
                    break;
                }
            }
        }

        return new WeakEdgesResponse(focusEntity, candidates.size(), List.copyOf(out));
    }

    private List<PythonGraphClient.Triple> retrieveRealTriples(String entity) {
        if (cache != null) {
            String cacheKey = RedisKeys.graphEntity(graphClient.spaceId(), entity);
            var cached = cache.get(cacheKey, GraphResponse.class);
            if (cached.isPresent() && cached.get().available() && cached.get().edges() != null && !cached.get().edges().isEmpty()) {
                return cached.get().edges().stream()
                        .filter(e -> e.source() != null && !e.source().isBlank()
                                && e.label() != null && !e.label().isBlank()
                                && e.target() != null && !e.target().isBlank())
                        .map(e -> new PythonGraphClient.Triple(e.source(), e.label(), e.target(), e.score()))
                        .toList();
            }
        }
        PythonGraphClient.PythonGraphResponse response = graphClient.retrieve(entity, 24);
        if (response == null || response.triples() == null) {
            return List.of();
        }
        return response.triples().stream()
                .filter(t -> t != null
                        && t.subject() != null && !t.subject().isBlank()
                        && t.predicate() != null && !t.predicate().isBlank()
                        && t.object() != null && !t.object().isBlank())
                .toList();
    }

    private Set<String> extractAnalyzedTripleKeys(WrongQuestionAnalysisEntity analysis) {
        if (analysis == null || analysis.getRelatedTriplesJson() == null || analysis.getRelatedTriplesJson().isBlank()) {
            return Set.of();
        }
        try {
            List<Map<String, Object>> raw = json.readValue(analysis.getRelatedTriplesJson(), new TypeReference<>() {});
            Set<String> keys = new LinkedHashSet<>();
            for (Map<String, Object> item : raw) {
                String s = Objects.toString(item.get("subject"), "").trim();
                String p = Objects.toString(item.get("predicate"), "").trim();
                String o = Objects.toString(item.get("object"), "").trim();
                if (!s.isEmpty() && !p.isEmpty() && !o.isEmpty()) {
                    keys.add(edgeKey(s, p, o));
                }
            }
            return keys;
        } catch (Exception ignored) {
            return Set.of();
        }
    }

    private QuizQuestionEntity pickVerificationQuestion(CandidatePoint cand) {
        if (cand.openWrong() != null) {
            Long wrongQId = cand.openWrong().getQuestionId();
            for (QuizQuestionEntity q : cand.questions()) {
                if (!Objects.equals(q.getId(), wrongQId)) {
                    return q;
                }
            }
        }
        return cand.questions().getFirst();
    }

    private QuizService.QuestionView toSafeQuestionView(QuizQuestionEntity q, KnowledgePointEntity kp) {
        List<QuizService.OptionView> options = List.of();
        if (q.getOptionsJson() != null && !q.getOptionsJson().isBlank()) {
            try {
                options = json.readValue(q.getOptionsJson(), new TypeReference<>() {});
            } catch (Exception ignored) {
                options = List.of();
            }
        }
        return new QuizService.QuestionView(
                q.getId(),
                q.getCourseId(),
                kp.getId(),
                q.getQuestionType(),
                q.getStem(),
                options,
                kp.getName(),
                q.getDifficulty()
        );
    }

    private String buildReasonHint(CandidatePoint cand, WrongQuestionAnalysisEntity analysis) {
        if (cand.openWrong() != null) {
            if (analysis != null && analysis.getErrorType() != null && !analysis.getErrorType().isBlank()) {
                String cause = analysis.getRootCause() == null ? "" : analysis.getRootCause().trim();
                return "错题待消错（" + analysis.getErrorType() + "）" + (cause.isEmpty() ? "" : "：" + cause);
            }
            if (diagnosisMapper != null) {
                List<QuizOptionDiagnosisEntity> diags = diagnosisMapper.selectList(
                        new QueryWrapper<QuizOptionDiagnosisEntity>()
                                .eq("question_id", cand.openWrong().getQuestionId())
                                .eq("enabled", true)
                                .last("LIMIT 1")
                );
                if (!diags.isEmpty() && diags.getFirst().getRationale() != null) {
                    return "错题待消错：" + diags.getFirst().getRationale();
                }
            }
            return "该知识点存在未攻克错题（累计答错 " + cand.openWrong().getWrongCount() + " 次），需通过关系校准与变式题检验修补。";
        }
        double eff = cand.snapshot().effectiveMastery();
        if (eff <= 0.0 && cand.snapshot().peakMastery() <= 0.0) {
            return "当前知识点尚未完成实证练习（保持度 0%），完成完形与真题验证即可点亮知识边。";
        }
        return "按 14 天记忆半衰期计算当前有效保持度为 " + Math.round(eff) + "%（低于 60% 巩固阈值），建议及时修补激活。";
    }

    private static List<String> buildClozeOptions(String subject, String expectedPredicate, String object, List<String> poolPredicates) {
        List<String> distractors = new ArrayList<>();
        for (String p : poolPredicates) {
            if (!p.equals(expectedPredicate) && !distractors.contains(p)) {
                distractors.add(p);
                if (distractors.size() >= 3) break;
            }
        }
        for (String fallback : FALLBACK_PREDICATE_DISTRACTORS) {
            if (distractors.size() >= 3) break;
            if (!fallback.equals(expectedPredicate) && !distractors.contains(fallback)) {
                distractors.add(fallback);
            }
        }
        List<String> options = new ArrayList<>(4);
        options.addAll(distractors.subList(0, Math.min(3, distractors.size())));
        int targetPos = Math.floorMod(Objects.hash(subject, expectedPredicate, object), options.size() + 1);
        options.add(targetPos, expectedPredicate);
        return List.copyOf(options);
    }

    private static boolean matchesEntity(KnowledgePointEntity kp, String target) {
        if (target == null || target.isBlank() || kp == null) return false;
        String t = target.trim();
        return (kp.getGraphEntity() != null && kp.getGraphEntity().trim().equalsIgnoreCase(t))
                || (kp.getName() != null && kp.getName().trim().equalsIgnoreCase(t));
    }

    private static String edgeKey(String s, String p, String o) {
        return s.trim() + "\t" + p.trim() + "\t" + o.trim();
    }

    private record CandidatePoint(
            KnowledgePointEntity kp,
            MasteryRetentionPolicy.RetentionSnapshot snapshot,
            WrongQuestionEntity openWrong,
            List<QuizQuestionEntity> questions,
            double priority
    ) { }

    public record WeakEdgeItem(
            String id,
            Long courseId,
            Long knowledgePointId,
            String knowledgePointName,
            String subject,
            String predicate,
            String object,
            double score,
            String sourceKind,
            String remediationMode,
            double effectiveMastery,
            String reasonHint,
            String clozeKind,
            List<String> clozeOptions,
            Long sourceQuestionId,
            QuizService.QuestionView verificationQuestion
    ) { }

    public record WeakEdgesResponse(
            String focusEntity,
            int weakPointCount,
            List<WeakEdgeItem> items
    ) { }
}
