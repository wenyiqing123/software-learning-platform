package edu.wfust.learning.platform.studyplan;

import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.StudyPlanMapper;
import edu.wfust.learning.platform.mapper.SpacedReviewMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class StudyPlanService {
    public static final String CUSTOM_REASON_PREFIX = "助教建议 · ";
    public static final String MODE_BLOCKED = "BLOCKED";
    public static final String MODE_INTERLEAVED = "INTERLEAVED";
    private static final int REVIEW_MINUTES=5, READ_MINUTES=15, PRACTICE_MINUTES=10, FLASHCARD_MINUTES=3;
    private final StudyPlanMapper plans;
    private final SpacedReviewMapper reviews;
    private final Clock clock;
    private final MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();

    public StudyPlanService(StudyPlanMapper plans,SpacedReviewMapper reviews,Clock clock) {
        this.plans=plans;this.reviews=reviews;this.clock=clock;
    }

    @Transactional
    public PlanView today(long userId) {
        LocalDate date=LocalDate.now(clock);
        StudyPlanMapper.PlanRow existing=plans.findPlan(userId,date);
        return generate(userId,existing==null?30:existing.budgetMinutes());
    }

    @Transactional
    public PlanView generate(long userId,int budget) {
        return generate(userId, budget, MODE_BLOCKED);
    }

    @Transactional
    public PlanView generate(long userId,int budget,String scheduleMode) {
        if(budget<5 || budget>240) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"每日学习时长需在 5–240 分钟之间");
        String resolvedMode = normalizeScheduleMode(scheduleMode);
        LocalDate date=LocalDate.now(clock);
        reviews.synchronizeOpenWrongQuestions(userId);
        reviews.reopenNewlyUnmastered(userId);
        reviews.resetAfterNewAttempt(userId);
        StudyPlanMapper.PlanRow plan=new StudyPlanMapper.PlanRow(null,userId,date,budget);
        plans.savePlan(plan);
        plan=plans.findPlan(userId,date);
        if(plan==null) throw new IllegalStateException("无法保存每日学习计划");
        List<StudyPlanMapper.TaskRow> previous=plans.tasks(userId,plan.id());
        Map<String,StudyPlanMapper.TaskRow> finalized=new LinkedHashMap<>();
        int preservedCustomMinutes = 0;
        int maxOrder = 0;
        for(var task:previous) {
            if (task.sortOrder() != null) {
                maxOrder = Math.max(maxOrder, task.sortOrder());
            }
            if(!"PENDING".equals(task.state())) {
                finalized.put(key(task.type(),task.targetId()),task);
            } else if (isCustomTask(task)) {
                // 保留经学生审批/手动追加的待办任务，避免切换至今日计划页刷新时被删除
                finalized.put(key(task.type(),task.targetId()),task);
                preservedCustomMinutes += task.minutes() == null ? 0 : Math.max(0, task.minutes());
            }
        }
        plans.deletePending(userId,plan.id());
        int completedMinutes=plans.completedMinutes(userId,plan.id());
        if(completedMinutes>budget) throw new ResponseStatusException(HttpStatus.CONFLICT,"已完成任务预计用时超过新预算，请提高预算后刷新");
        int remaining=Math.max(0, budget-completedMinutes-preservedCustomMinutes),order=maxOrder+1;
        LocalDateTime tomorrow=date.plusDays(1).atStartOfDay();

        List<CandidateTask> reviewQueue = new ArrayList<>();
        var rawReviews = plans.reviewCandidates(userId,tomorrow);
        if (rawReviews != null) {
            for (var candidate : rawReviews) {
                reviewQueue.add(new CandidateTask("REVIEW", candidate.getTargetId(), candidate.getTitle(),
                        candidate.getDetail(), REVIEW_MINUTES, "已到复习时间", candidate.getCourseId()));
            }
        }
        List<CandidateTask> readingQueue = new ArrayList<>();
        var rawReadings = plans.readingCandidates(userId);
        if (rawReadings != null) {
            for (var candidate : rawReadings) {
                readingQueue.add(new CandidateTask("READING", candidate.getTargetId(), candidate.getTitle(),
                        candidate.getDetail(), READ_MINUTES, "课程小节尚未标记完成", candidate.getCourseId()));
            }
        }
        List<CandidateTask> practiceQueue = new ArrayList<>();
        record ScoredPractice(StudyPlanMapper.PracticeCandidate candidate, double effective, boolean prereqReady) { }
        List<ScoredPractice> practiceList = new ArrayList<>();
        var rawPractice = plans.practiceCandidates(userId);
        if (rawPractice != null) {
            List<Long> rawUnlocked = plans.unlockedKnowledgePointIds(userId);
            Set<Long> unlockedIds = rawUnlocked == null ? Set.of() : new HashSet<>(rawUnlocked);
            for (var candidate : rawPractice) {
                double effective = retentionPolicy.evaluate(
                        candidate.getMastery(), candidate.getPeakMastery(), candidate.getLastStudiedAt(), clock).effectiveMastery();
                if (effective < MasteryRetentionPolicy.MASTERED_THRESHOLD) {
                    List<Long> prereqIds = parsePrerequisiteIds(candidate.getPrerequisitesJson());
                    boolean prereqReady = prereqIds.isEmpty() || unlockedIds.containsAll(prereqIds);
                    practiceList.add(new ScoredPractice(candidate, effective, prereqReady));
                }
            }
            practiceList.sort(Comparator.comparing(ScoredPractice::prereqReady).reversed()
                    .thenComparingDouble(ScoredPractice::effective));
        }
        for (var sp : practiceList) {
            var candidate = sp.candidate();
            long roundedEffective = Math.round(sp.effective());
            String reason = sp.prereqReady()
                    ? "先修已就绪 · 当前保持估值 " + roundedEffective + "%，建议靶向巩固"
                    : "存在未达标先修，建议优先完成前置阅读（当前保持估值 " + roundedEffective + "%）";
            practiceQueue.add(new CandidateTask("PRACTICE", candidate.getTargetId(), candidate.getTitle(),
                    candidate.getDetail(), PRACTICE_MINUTES, reason, candidate.getCourseId()));
        }

        if (MODE_INTERLEAVED.equals(resolvedMode)) {
            int rIdx = 0, rdIdx = 0, pIdx = 0;
            String lastType = "";
            boolean progressed = true;
            while (progressed && remaining > 0) {
                progressed = false;
                List<String> cycle = List.of("REVIEW", "READING", "PRACTICE");
                for (String type : cycle) {
                    if (type.equals(lastType) && hasOtherFitting(type, remaining, finalized, reviewQueue, rIdx, readingQueue, rdIdx, practiceQueue, pIdx)) {
                        continue;
                    }
                    if ("REVIEW".equals(type)) {
                        int[] next = pickNextFit(reviewQueue, rIdx, remaining, finalized);
                        rIdx = next[1];
                        if (next[0] >= 0) {
                            var c = reviewQueue.get(next[0]);
                            remaining = add(plan, userId, c.type(), c.targetId(), c.title(), c.detail(), c.minutes(),
                                    c.reason() + " · 穿插编排", remaining, order++, finalized, c.courseId());
                            lastType = c.type();
                            progressed = true;
                        }
                    } else if ("READING".equals(type)) {
                        int[] next = pickNextFit(readingQueue, rdIdx, remaining, finalized);
                        rdIdx = next[1];
                        if (next[0] >= 0) {
                            var c = readingQueue.get(next[0]);
                            remaining = add(plan, userId, c.type(), c.targetId(), c.title(), c.detail(), c.minutes(),
                                    c.reason() + " · 穿插编排", remaining, order++, finalized, c.courseId());
                            lastType = c.type();
                            progressed = true;
                        }
                    } else {
                        int[] next = pickNextFit(practiceQueue, pIdx, remaining, finalized);
                        pIdx = next[1];
                        if (next[0] >= 0) {
                            var c = practiceQueue.get(next[0]);
                            remaining = add(plan, userId, c.type(), c.targetId(), c.title(), c.detail(), c.minutes(),
                                    c.reason() + " · 穿插编排", remaining, order++, finalized, c.courseId());
                            lastType = c.type();
                            progressed = true;
                        }
                    }
                }
            }
        } else {
            for (var c : reviewQueue) {
                remaining = add(plan, userId, c.type(), c.targetId(), c.title(), c.detail(), c.minutes(), c.reason(), remaining, order++, finalized, c.courseId());
            }
            for (var c : readingQueue) {
                remaining = add(plan, userId, c.type(), c.targetId(), c.title(), c.detail(), c.minutes(), c.reason(), remaining, order++, finalized, c.courseId());
            }
            for (var c : practiceQueue) {
                remaining = add(plan, userId, c.type(), c.targetId(), c.title(), c.detail(), c.minutes(), c.reason(), remaining, order++, finalized, c.courseId());
            }
        }
        return view(plan, plans.tasks(userId, plan.id()), resolvedMode);
    }

    /**
     * FSRS-DSR 未来 N 天复习负荷预测（逾期到期项归并至今日，估算每日所需复习分钟数与高峰日）。
     */
    @Transactional(readOnly = true)
    public ForecastView forecast(long userId, int days) {
        int horizon = Math.max(1, Math.min(14, days));
        LocalDate today = LocalDate.now(clock);
        LocalDateTime endExclusive = today.plusDays(horizon).atStartOfDay();

        Map<LocalDate, Integer> reviewCounts = new LinkedHashMap<>();
        Map<LocalDate, Integer> flashcardCounts = new LinkedHashMap<>();
        for (int i = 0; i < horizon; i++) {
            LocalDate d = today.plusDays(i);
            reviewCounts.put(d, 0);
            flashcardCounts.put(d, 0);
        }

        List<LocalDateTime> dueReviews = plans.activeReviewDueDates(userId, endExclusive);
        if (dueReviews != null) {
            for (LocalDateTime dt : dueReviews) {
                if (dt == null) continue;
                LocalDate bucket = dt.toLocalDate().isBefore(today) ? today : dt.toLocalDate();
                if (reviewCounts.containsKey(bucket)) {
                    reviewCounts.computeIfPresent(bucket, (k, v) -> v + 1);
                }
            }
        }
        List<LocalDateTime> dueCards = plans.flashcardDueDates(userId, endExclusive);
        if (dueCards != null) {
            for (LocalDateTime dt : dueCards) {
                if (dt == null) continue;
                LocalDate bucket = dt.toLocalDate().isBefore(today) ? today : dt.toLocalDate();
                if (flashcardCounts.containsKey(bucket)) {
                    flashcardCounts.computeIfPresent(bucket, (k, v) -> v + 1);
                }
            }
        }

        List<ForecastDay> dayList = new ArrayList<>(horizon);
        LocalDate peakDate = today;
        int peakMinutes = -1;
        int totalDue = 0;
        for (int i = 0; i < horizon; i++) {
            LocalDate d = today.plusDays(i);
            int r = reviewCounts.getOrDefault(d, 0);
            int f = flashcardCounts.getOrDefault(d, 0);
            int est = r * REVIEW_MINUTES + f * FLASHCARD_MINUTES;
            totalDue += r + f;
            boolean overloaded = est >= 45;
            if (est > peakMinutes) {
                peakMinutes = est;
                peakDate = d;
            }
            dayList.add(new ForecastDay(d, r, f, r + f, est, overloaded));
        }
        return new ForecastView(horizon, totalDue, peakDate, Math.max(0, peakMinutes), dayList);
    }

    private static String normalizeScheduleMode(String raw) {
        if (raw == null || raw.isBlank()) return MODE_BLOCKED;
        String upper = raw.trim().toUpperCase(java.util.Locale.ROOT);
        return MODE_INTERLEAVED.equals(upper) ? MODE_INTERLEAVED : MODE_BLOCKED;
    }

    private int[] pickNextFit(List<CandidateTask> queue, int startIdx, int remaining, Map<String, StudyPlanMapper.TaskRow> finalized) {
        int i = startIdx;
        while (i < queue.size()) {
            CandidateTask c = queue.get(i);
            if (!finalized.containsKey(key(c.type(), c.targetId())) && remaining >= c.minutes()) {
                return new int[]{i, i + 1};
            }
            i++;
        }
        return new int[]{-1, i};
    }

    private boolean hasOtherFitting(
            String excluded, int remaining, Map<String, StudyPlanMapper.TaskRow> finalized,
            List<CandidateTask> reviews, int rIdx,
            List<CandidateTask> readings, int rdIdx,
            List<CandidateTask> practices, int pIdx
    ) {
        if (!"REVIEW".equals(excluded) && pickNextFit(reviews, rIdx, remaining, finalized)[0] >= 0) return true;
        if (!"READING".equals(excluded) && pickNextFit(readings, rdIdx, remaining, finalized)[0] >= 0) return true;
        return !"PRACTICE".equals(excluded) && pickNextFit(practices, pIdx, remaining, finalized)[0] >= 0;
    }

    private record CandidateTask(String type, long targetId, String title, String detail, int minutes, String reason, Long courseId) { }

    @Transactional
    public AddItemResult addCustomItem(long userId, AddItemRequest request) {
        if (request == null || request.type() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "学习计划任务类型无效");
        }
        String type = request.type().trim().toUpperCase(java.util.Locale.ROOT);
        if (!List.of("REVIEW", "READING", "PRACTICE").contains(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的学习计划任务类型");
        }
        int minutes = resolveCustomMinutes(type, request.minutes());
        ResolvedTarget target = resolveCustomTarget(userId, type, request.targetId(), request.knowledgePointId());

        LocalDate date = LocalDate.now(clock);
        StudyPlanMapper.PlanRow plan = plans.findPlan(userId, date);
        if (plan == null) {
            plans.savePlan(new StudyPlanMapper.PlanRow(null, userId, date, 30));
            plan = plans.findPlan(userId, date);
            if (plan == null) {
                throw new IllegalStateException("无法保存每日学习计划");
            }
        }
        StudyPlanMapper.TaskRow existing = plans.findTaskByTypeAndTarget(userId, plan.id(), type, target.targetId());
        if (existing != null) {
            return new AddItemResult(taskView(existing), true);
        }
        int maxOrder = 0;
        List<StudyPlanMapper.TaskRow> currentTasks = plans.tasks(userId, plan.id());
        if (currentTasks != null) {
            for (var task : currentTasks) {
                if (task.sortOrder() != null) {
                    maxOrder = Math.max(maxOrder, task.sortOrder());
                }
            }
        }
        String reason = normalizeCustomReason(request.reason());
        plans.insertTask(new StudyPlanMapper.TaskRow(
                null,
                plan.id(),
                userId,
                type,
                target.targetId(),
                truncate(target.title(), 300),
                truncate(target.detail(), 500),
                minutes,
                reason,
                "PENDING",
                maxOrder + 1,
                target.courseId()
        ));
        StudyPlanMapper.TaskRow saved = plans.findTaskByTypeAndTarget(userId, plan.id(), type, target.targetId());
        if (saved == null) {
            throw new IllegalStateException("追加学习计划任务失败");
        }
        return new AddItemResult(taskView(saved), false);
    }

    private ResolvedTarget resolveCustomTarget(long userId, String type, Long targetId, Long knowledgePointId) {
        return switch (type) {
            case "REVIEW" -> {
                if (targetId == null || targetId <= 0) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "错题复习任务必须指定有效的错题编号");
                }
                reviews.synchronizeOpenWrongQuestions(userId);
                reviews.reopenNewlyUnmastered(userId);
                reviews.resetAfterNewAttempt(userId);
                var candidate = plans.findOwnedReviewTarget(userId, targetId);
                if (candidate == null) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "错题记录不存在、不属于当前用户或已掌握");
                }
                yield new ResolvedTarget(candidate.getTargetId(), candidate.getTitle(), candidate.getDetail(), candidate.getCourseId());
            }
            case "READING" -> {
                StudyPlanMapper.ReadingCandidate candidate = targetId != null && targetId > 0
                        ? plans.findReadingTarget(targetId)
                        : (knowledgePointId != null && knowledgePointId > 0
                            ? plans.findFirstReadingTargetByKnowledgePoint(knowledgePointId)
                            : null);
                if (targetId == null && (knowledgePointId == null || knowledgePointId <= 0)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "课程阅读任务必须指定小节或知识点编号");
                }
                if (candidate == null) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "对应的启用课程小节不存在");
                }
                yield new ResolvedTarget(candidate.getTargetId(), candidate.getTitle(), candidate.getDetail(), candidate.getCourseId());
            }
            case "PRACTICE" -> {
                StudyPlanMapper.PracticeCandidate candidate = targetId != null && targetId > 0
                        ? plans.findPracticeTarget(targetId)
                        : (knowledgePointId != null && knowledgePointId > 0
                            ? plans.findFirstPracticeTargetByKnowledgePoint(knowledgePointId)
                            : null);
                if (targetId == null && (knowledgePointId == null || knowledgePointId <= 0)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "专项练习任务必须指定题目或知识点编号");
                }
                if (candidate == null) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "对应的启用练习题目不存在");
                }
                yield new ResolvedTarget(candidate.getTargetId(), candidate.getTitle(), candidate.getDetail(), candidate.getCourseId());
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的学习计划任务类型");
        };
    }

    private static int resolveCustomMinutes(String type, Integer requested) {
        if (requested == null) {
            return switch (type) {
                case "REVIEW" -> REVIEW_MINUTES;
                case "READING" -> READ_MINUTES;
                default -> PRACTICE_MINUTES;
            };
        }
        if (requested < 5 || requested > 60) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "单项计划建议时长需在 5–60 分钟之间");
        }
        return requested;
    }

    private static boolean isCustomTask(StudyPlanMapper.TaskRow task) {
        return task != null && task.reason() != null && task.reason().startsWith(CUSTOM_REASON_PREFIX);
    }

    private static String normalizeCustomReason(String raw) {
        String clean = raw == null ? "" : raw.replaceAll("[\\r\\n]+", " ").trim();
        if (clean.isEmpty()) {
            clean = "基于薄弱项与图谱诊断确认追加";
        }
        String prefixed = clean.startsWith(CUSTOM_REASON_PREFIX) ? clean : CUSTOM_REASON_PREFIX + clean;
        return truncate(prefixed, 300);
    }

    static List<Long> parsePrerequisiteIds(String prerequisitesJson) {
        if (prerequisitesJson == null) {
            return List.of();
        }
        String trimmed = prerequisitesJson.trim();
        if (trimmed.isEmpty() || "[]".equals(trimmed)) {
            return List.of();
        }
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        if (trimmed.isEmpty()) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (String token : trimmed.split(",")) {
            String cleaned = token.replace("\"", "").trim();
            if (cleaned.isEmpty()) {
                continue;
            }
            try {
                long value = Long.parseLong(cleaned);
                if (value > 0) {
                    ids.add(value);
                }
            } catch (NumberFormatException ignored) {
                return List.of();
            }
        }
        return ids;
    }

    private static String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private record ResolvedTarget(Long targetId, String title, String detail, Long courseId) { }

    private int add(StudyPlanMapper.PlanRow plan,long userId,String type,long targetId,String title,String detail,int minutes,
                    String reason,int remaining,int order,Map<String,StudyPlanMapper.TaskRow> finalized,Long courseId) {
        if(finalized.containsKey(key(type,targetId)) || remaining<minutes) return remaining;
        plans.insertTask(new StudyPlanMapper.TaskRow(null,plan.id(),userId,type,targetId,title,detail,minutes,reason,"PENDING",order,courseId));
        return remaining-minutes;
    }

    @Transactional
    public PlanTaskView updateTask(long userId,long taskId,String action) {
        if(!List.of("COMPLETE","SKIP").contains(action)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"任务操作无效");
        LocalDate date=LocalDate.now(clock);
        StudyPlanMapper.PlanRow plan=plans.findPlan(userId,date);
        StudyPlanMapper.TaskRow task=plan==null?null:plans.findTask(userId,plan.id(),taskId);
        if(task==null) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"学习任务不存在");
        String next="COMPLETE".equals(action)?"COMPLETED":"SKIPPED";
        if("PENDING".equals(task.state()) && "COMPLETED".equals(next)) validateEvidence(userId,task,date);
        if("PENDING".equals(task.state())) plans.updateState(userId,plan.id(),taskId,next,"COMPLETED".equals(next)?LocalDateTime.now(clock):null);
        return taskView(plans.findTask(userId,plan.id(),taskId));
    }

    private void validateEvidence(long userId,StudyPlanMapper.TaskRow task,LocalDate date) {
        LocalDateTime start=date.atStartOfDay(),end=date.plusDays(1).atStartOfDay();
        boolean complete=switch(task.type()) {
            case "READING" -> plans.sectionCompleted(userId,task.targetId())>0;
            case "PRACTICE" -> plans.hasCorrectAttempt(userId,task.targetId(),start,end)>0;
            case "REVIEW" -> plans.hasCorrectReview(userId,task.targetId(),start,end)>0;
            default -> false;
        };
        if(!complete) throw new ResponseStatusException(HttpStatus.CONFLICT,"请先完成对应课程阅读、正确作答或复习，再标记计划任务完成");
    }

    private PlanView view(StudyPlanMapper.PlanRow plan,List<StudyPlanMapper.TaskRow> rows,String scheduleMode) {
        return new PlanView(plan.id(),plan.planDate(),plan.budgetMinutes(),rows.stream().map(this::taskView).toList(),scheduleMode);
    }
    private PlanTaskView taskView(StudyPlanMapper.TaskRow row) {
        String path=switch(row.type()) {
            case "REVIEW" -> "/review?wrongQuestionId="+row.targetId();
            case "READING" -> "/courses?courseId="+row.courseId()+"&sectionId="+row.targetId();
            case "PRACTICE" -> "/practice?questionId="+row.targetId();
            default -> "/";
        };
        return new PlanTaskView(row.id(),row.type(),row.targetId(),row.title(),row.detail(),row.minutes(),row.reason(),row.state(),path);
    }
    private String key(String type,long id){return type+":"+id;}
    public record AddItemRequest(String type,Long targetId,Long knowledgePointId,Integer minutes,String reason) { }
    public record AddItemResult(PlanTaskView task,boolean alreadyExists) { }
    public record PlanView(Long id,LocalDate date,int budgetMinutes,List<PlanTaskView> tasks,String scheduleMode) {
        public PlanView(Long id,LocalDate date,int budgetMinutes,List<PlanTaskView> tasks) {
            this(id,date,budgetMinutes,tasks,MODE_BLOCKED);
        }
    }
    public record PlanTaskView(Long id,String type,Long targetId,String title,String detail,int minutes,String reason,String state,String path) { }
    public record ForecastDay(LocalDate date,int reviewDueCount,int flashcardDueCount,int totalCount,int estimatedMinutes,boolean overloaded) { }
    public record ForecastView(int days,int totalDueCount,LocalDate peakDate,int peakEstimatedMinutes,List<ForecastDay> items) { }
}
