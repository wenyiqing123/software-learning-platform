package edu.wfust.learning.platform.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface LearningReportMapper {
    @Select("""
        SELECT COUNT(s.id) AS totalSections,
               COALESCE(SUM(CASE WHEN p.completed=TRUE THEN 1 ELSE 0 END),0) AS completedSections,
               COALESCE(SUM(CASE WHEN p.completed=TRUE AND p.updated_at>=#{start} AND p.updated_at<#{end} THEN 1 ELSE 0 END),0) AS completedInPeriod
        FROM course_study_section s JOIN course c ON c.id=s.course_id AND c.enabled=TRUE
        LEFT JOIN course_study_progress p ON p.section_id=s.id AND p.user_id=#{userId}
        WHERE (#{courseId} IS NULL OR c.id=#{courseId})
        """)
    ReadingSummary reading(@Param("userId") Long userId, @Param("courseId") Long courseId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
        SELECT ch.id AS chapterId,ch.name AS chapterName,COUNT(s.id) AS totalSections,
               COALESCE(SUM(CASE WHEN p.completed=TRUE THEN 1 ELSE 0 END),0) AS completedSections,
               COALESCE(SUM(CASE WHEN p.completed=TRUE AND p.updated_at>=#{start} AND p.updated_at<#{end} THEN 1 ELSE 0 END),0) AS completedInPeriod
        FROM course_chapter ch JOIN course c ON c.id=ch.course_id AND c.enabled=TRUE
        LEFT JOIN course_study_section s ON s.chapter_id=ch.id
        LEFT JOIN course_study_progress p ON p.section_id=s.id AND p.user_id=#{userId}
        WHERE (#{courseId} IS NULL OR c.id=#{courseId})
        GROUP BY ch.id,ch.name,ch.sort_order ORDER BY c.id,ch.sort_order,ch.id
        """)
    List<ChapterSummary> chapters(@Param("userId") Long userId, @Param("courseId") Long courseId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
        SELECT COUNT(*) AS attempts,COALESCE(SUM(CASE WHEN a.is_correct=TRUE THEN 1 ELSE 0 END),0) AS correct
        FROM quiz_attempt a JOIN quiz_question q ON q.id=a.question_id AND q.enabled=TRUE JOIN course c ON c.id=q.course_id AND c.enabled=TRUE
        WHERE a.user_id=#{userId} AND a.submitted_at>=#{start} AND a.submitted_at<#{end} AND (#{courseId} IS NULL OR c.id=#{courseId})
        """)
    PracticeSummary practice(@Param("userId") Long userId, @Param("courseId") Long courseId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
        SELECT COUNT(*) AS reviews,COALESCE(SUM(CASE WHEN l.is_correct=TRUE THEN 1 ELSE 0 END),0) AS correct
        FROM spaced_review_log l JOIN wrong_question w ON w.id=l.wrong_question_id
        JOIN quiz_question q ON q.id=w.question_id AND q.enabled=TRUE JOIN course c ON c.id=q.course_id AND c.enabled=TRUE
        WHERE l.user_id=#{userId} AND l.reviewed_at>=#{start} AND l.reviewed_at<#{end} AND (#{courseId} IS NULL OR c.id=#{courseId})
        """)
    ReviewSummary reviews(@Param("userId") Long userId, @Param("courseId") Long courseId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
        SELECT COUNT(t.id) AS totalTasks,COALESCE(SUM(CASE WHEN t.state='COMPLETED' THEN 1 ELSE 0 END),0) AS completedTasks,
               COALESCE(SUM(t.minutes),0) AS plannedMinutes,COALESCE(SUM(CASE WHEN t.state='COMPLETED' THEN t.minutes ELSE 0 END),0) AS completedMinutes
        FROM daily_study_plan p JOIN daily_study_task t ON t.plan_id=p.id
        WHERE p.user_id=#{userId} AND p.plan_date>=#{fromDate} AND p.plan_date<#{toDate}
        """)
    PlanSummary plans(@Param("userId") Long userId, @Param("fromDate") LocalDate fromDate, @Param("toDate") LocalDate toDate);

    @Select("""
        SELECT DATE(a.submitted_at) AS day,COUNT(*) AS attempts,COALESCE(SUM(CASE WHEN a.is_correct=TRUE THEN 1 ELSE 0 END),0) AS correct
        FROM quiz_attempt a JOIN quiz_question q ON q.id=a.question_id AND q.enabled=TRUE JOIN course c ON c.id=q.course_id AND c.enabled=TRUE
        WHERE a.user_id=#{userId} AND a.submitted_at>=#{start} AND a.submitted_at<#{end} AND (#{courseId} IS NULL OR c.id=#{courseId})
        GROUP BY DATE(a.submitted_at) ORDER BY day
        """)
    List<DailyPractice> dailyPractice(@Param("userId") Long userId, @Param("courseId") Long courseId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
        SELECT DATE(p.updated_at) AS day,COUNT(*) AS completed
        FROM course_study_progress p JOIN course_study_section s ON s.id=p.section_id JOIN course c ON c.id=s.course_id AND c.enabled=TRUE
        WHERE p.user_id=#{userId} AND p.completed=TRUE AND p.updated_at>=#{start} AND p.updated_at<#{end} AND (#{courseId} IS NULL OR c.id=#{courseId})
        GROUP BY DATE(p.updated_at) ORDER BY day
        """)
    List<DailyReading> dailyReading(@Param("userId") Long userId, @Param("courseId") Long courseId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
        SELECT kp.id AS pointId,kp.name AS pointName,COALESCE(m.mastery_score,0) AS mastery,
               m.peak_mastery AS peakMastery,m.last_studied_at AS lastStudiedAt,
               COALESCE(m.attempt_count,0) AS attempts,COALESCE(m.correct_count,0) AS correct,
               COALESCE((SELECT COUNT(*) FROM spaced_review_schedule sr JOIN wrong_question w ON w.id=sr.wrong_question_id AND w.status<>'MASTERED' JOIN quiz_question q2 ON q2.id=w.question_id AND q2.enabled=TRUE WHERE sr.user_id=#{userId} AND sr.state='ACTIVE' AND sr.due_at<=CURRENT_TIMESTAMP(6) AND q2.knowledge_point_id=kp.id),0) AS dueReviewCount
        FROM knowledge_point kp JOIN course c ON c.id=kp.course_id AND c.enabled=TRUE
        LEFT JOIN knowledge_mastery m ON m.knowledge_point_id=kp.id AND m.user_id=#{userId}
        WHERE kp.enabled=TRUE AND (#{courseId} IS NULL OR c.id=#{courseId})
        ORDER BY c.id,kp.sort_order,kp.id
        """)
    List<KnowledgeSummary> knowledge(@Param("userId") Long userId, @Param("courseId") Long courseId);

    @Select("""
        SELECT
          COALESCE(SUM(CASE WHEN w.status <> 'MASTERED' THEN 1 ELSE 0 END), 0) AS unmasteredCount,
          COALESCE(SUM(CASE WHEN w.status = 'MASTERED' THEN 1 ELSE 0 END), 0) AS masteredTotal,
          COALESCE(SUM(CASE WHEN w.status = 'MASTERED' AND (
              (SELECT COUNT(DISTINCT rl.attempt_question_id)
               FROM wrong_question_remediation_log rl
               WHERE rl.user_id = w.user_id AND rl.source_question_id = w.question_id
                 AND rl.is_correct = TRUE AND rl.verification_mode = 'SIMILAR_VARIANT') >= 2
              OR (
                  EXISTS (
                      SELECT 1 FROM wrong_question_remediation_log rl1
                      WHERE rl1.user_id = w.user_id AND rl1.source_question_id = w.question_id
                        AND rl1.is_correct = TRUE AND rl1.verification_mode = 'ORIGINAL_REDO'
                  )
                  AND EXISTS (
                      SELECT 1 FROM wrong_question_remediation_log rl2
                      WHERE rl2.user_id = w.user_id AND rl2.source_question_id = w.question_id
                        AND rl2.is_correct = TRUE AND rl2.verification_mode = 'SIMILAR_VARIANT'
                  )
              )
          ) THEN 1 ELSE 0 END), 0) AS verifiedCount,
          COALESCE(SUM(CASE WHEN w.status = 'MASTERED' AND w.mastered_at >= #{start} AND w.mastered_at < #{end} THEN 1 ELSE 0 END), 0) AS periodRemediatedCount
        FROM wrong_question w
        JOIN quiz_question q ON q.id = w.question_id AND q.enabled = TRUE
        JOIN course c ON c.id = q.course_id AND c.enabled = TRUE
        WHERE w.user_id = #{userId} AND (#{courseId} IS NULL OR c.id = #{courseId})
        """)
    WrongRemediationSummary wrongRemediation(@Param("userId") Long userId, @Param("courseId") Long courseId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
        SELECT a.error_type AS errorType, COUNT(*) AS count
        FROM wrong_question_analysis a
        JOIN quiz_question q ON q.id = a.question_id AND q.enabled = TRUE
        JOIN course c ON c.id = q.course_id AND c.enabled = TRUE
        WHERE a.user_id = #{userId} AND (#{courseId} IS NULL OR c.id = #{courseId})
        GROUP BY a.error_type
        ORDER BY count DESC, a.error_type ASC
        LIMIT 6
        """)
    List<ErrorTypeItem> errorTypeDistribution(@Param("userId") Long userId, @Param("courseId") Long courseId);

    @Select("""
        SELECT c.id AS cycleId,
               c.course_id AS courseId,
               co.name AS courseName,
               c.profile_type AS profileType,
               c.status AS status,
               c.threshold_score AS thresholdScore,
               c.average_gain AS averageGain,
               c.resolved_weak_count AS resolvedWeakCount,
               c.guidance_json AS guidanceJson,
               c.updated_at AS updatedAt
        FROM cognitive_diagnosis_cycle c
        JOIN course co ON co.id = c.course_id AND co.enabled = TRUE
        WHERE c.user_id = #{userId}
          AND (#{courseId} IS NULL OR c.course_id = #{courseId})
        ORDER BY c.updated_at DESC, c.id DESC
        LIMIT 1
        """)
    DiagnosisCycleSummary latestDiagnosisCycle(@Param("userId") Long userId, @Param("courseId") Long courseId);

    @Select("""
        SELECT w.id AS wrongId,
               w.question_id AS questionId,
               q.course_id AS courseId,
               c.name AS courseName,
               q.knowledge_point_id AS pointId,
               kp.name AS pointName,
               q.question_type AS questionType,
               q.stem AS stem,
               w.wrong_count AS wrongCount,
               w.status AS status,
               w.last_wrong_at AS lastWrongAt,
               a.error_type AS errorType,
               a.root_cause AS rootCause,
               a.concept_contrast AS conceptContrast,
               COALESCE(a.related_triples_json, '[]') AS relatedTriplesJson
        FROM wrong_question w
        JOIN quiz_question q ON q.id = w.question_id AND q.enabled = TRUE
        JOIN course c ON c.id = q.course_id AND c.enabled = TRUE
        LEFT JOIN knowledge_point kp ON kp.id = q.knowledge_point_id AND kp.enabled = TRUE
        LEFT JOIN (
            SELECT a1.user_id, a1.question_id, a1.error_type, a1.root_cause, a1.concept_contrast, a1.related_triples_json
            FROM wrong_question_analysis a1
            JOIN (
                SELECT user_id, question_id, MAX(id) AS latest_id
                FROM wrong_question_analysis
                WHERE user_id = #{userId}
                GROUP BY user_id, question_id
            ) latest ON latest.latest_id = a1.id
        ) a ON a.user_id = w.user_id AND a.question_id = w.question_id
        WHERE w.user_id = #{userId}
          AND (#{courseId} IS NULL OR c.id = #{courseId})
        ORDER BY CASE WHEN w.status <> 'MASTERED' THEN 0 ELSE 1 END ASC,
                 w.wrong_count DESC,
                 w.last_wrong_at DESC,
                 w.id DESC
        LIMIT 30
        """)
    List<WrongPortfolioRow> wrongPortfolioItems(@Param("userId") Long userId, @Param("courseId") Long courseId);

    @Select("""
        SELECT f.id AS recordId,
               kp.id AS pointId,
               kp.name AS pointName,
               c.id AS courseId,
               c.name AS courseName,
               f.covered_count AS coveredCount,
               f.missing_count AS missingCount,
               f.misconception_count AS misconceptionCount,
               f.comprehension_score AS comprehensionScore,
               f.created_at AS createdAt
        FROM feynman_diagnosis_record f
        JOIN knowledge_point kp ON kp.id = f.knowledge_point_id AND kp.enabled = TRUE
        JOIN course c ON c.id = kp.course_id AND c.enabled = TRUE
        WHERE f.user_id = #{userId}
          AND (#{courseId} IS NULL OR c.id = #{courseId})
        ORDER BY f.created_at DESC, f.id DESC
        LIMIT 20
        """)
    List<FeynmanPortfolioRow> feynmanPortfolioRecords(@Param("userId") Long userId, @Param("courseId") Long courseId);

    @Select("""
        SELECT n.id AS noteId,
               n.title AS title,
               n.content AS content,
               n.tags_json AS tagsJson,
               COALESCE(c1.id, c2.id) AS courseId,
               COALESCE(c1.name, c2.name, '通用笔记') AS courseName,
               COALESCE(kp2.id, kp1.id) AS pointId,
               COALESCE(kp2.name, kp1.name, s.title, '') AS targetName,
               n.section_id AS sectionId,
               n.updated_at AS updatedAt
        FROM learning_note n
        LEFT JOIN course_study_section s ON s.id = n.section_id
        LEFT JOIN course c1 ON c1.id = s.course_id
        LEFT JOIN knowledge_point kp1 ON kp1.id = s.knowledge_point_id AND kp1.enabled = TRUE
        LEFT JOIN knowledge_point kp2 ON kp2.id = n.knowledge_point_id AND kp2.enabled = TRUE
        LEFT JOIN course c2 ON c2.id = kp2.course_id
        WHERE n.user_id = #{userId}
          AND (n.section_id IS NULL OR c1.enabled = TRUE)
          AND (n.knowledge_point_id IS NULL OR (kp2.enabled = TRUE AND c2.enabled = TRUE))
          AND (#{courseId} IS NULL OR COALESCE(c1.id, c2.id) = #{courseId})
        ORDER BY n.updated_at DESC, n.id DESC
        LIMIT 30
        """)
    List<NotePortfolioRow> notePortfolioItems(@Param("userId") Long userId, @Param("courseId") Long courseId);

    @Select("""
        SELECT 'SECTION' AS targetType,
               b.section_id AS targetId,
               s.title AS title,
               s.course_id AS courseId,
               c.name AS courseName,
               kp.id AS pointId,
               kp.name AS pointName,
               kp.graph_entity AS graphEntity,
               b.created_at AS createdAt
        FROM learning_section_bookmark b
        JOIN course_study_section s ON s.id = b.section_id
        JOIN course c ON c.id = s.course_id AND c.enabled = TRUE
        LEFT JOIN knowledge_point kp ON kp.id = s.knowledge_point_id AND kp.enabled = TRUE
        WHERE b.user_id = #{userId}
          AND (#{courseId} IS NULL OR c.id = #{courseId})
        ORDER BY b.created_at DESC
        LIMIT 20
        """)
    List<BookmarkPortfolioRow> sectionBookmarkPortfolio(@Param("userId") Long userId, @Param("courseId") Long courseId);

    @Select("""
        SELECT 'KNOWLEDGE_POINT' AS targetType,
               b.knowledge_point_id AS targetId,
               kp.name AS title,
               kp.course_id AS courseId,
               c.name AS courseName,
               kp.id AS pointId,
               kp.name AS pointName,
               kp.graph_entity AS graphEntity,
               b.created_at AS createdAt
        FROM learning_point_bookmark b
        JOIN knowledge_point kp ON kp.id = b.knowledge_point_id AND kp.enabled = TRUE
        JOIN course c ON c.id = kp.course_id AND c.enabled = TRUE
        WHERE b.user_id = #{userId}
          AND (#{courseId} IS NULL OR c.id = #{courseId})
        ORDER BY b.created_at DESC
        LIMIT 20
        """)
    List<BookmarkPortfolioRow> pointBookmarkPortfolio(@Param("userId") Long userId, @Param("courseId") Long courseId);

    @Select("""
        SELECT ev.stageCode AS stageCode, ev.occurredAt AS occurredAt
        FROM (
            SELECT 'PLANNING' AS stageCode, p.created_at AS occurredAt
            FROM daily_study_plan p
            WHERE p.user_id = #{userId} AND p.created_at >= #{start} AND p.created_at < #{end}

            UNION ALL
            SELECT 'PLANNING' AS stageCode, cdc.created_at AS occurredAt
            FROM cognitive_diagnosis_cycle cdc
            JOIN course c ON c.id = cdc.course_id AND c.enabled = TRUE
            WHERE cdc.user_id = #{userId} AND cdc.created_at >= #{start} AND cdc.created_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT 'READING' AS stageCode, sp.updated_at AS occurredAt
            FROM course_study_progress sp
            JOIN course_study_section s ON s.id = sp.section_id
            JOIN course c ON c.id = s.course_id AND c.enabled = TRUE
            WHERE sp.user_id = #{userId} AND sp.completed = TRUE
              AND sp.updated_at >= #{start} AND sp.updated_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT 'AI_SCAFFOLD' AS stageCode, m.created_at AS occurredAt
            FROM ai_message m
            JOIN ai_session ses ON ses.id = m.session_id
            WHERE ses.user_id = #{userId} AND m.role = 'USER'
              AND m.created_at >= #{start} AND m.created_at < #{end}

            UNION ALL
            SELECT 'MONITORING' AS stageCode, qa.submitted_at AS occurredAt
            FROM quiz_attempt qa
            JOIN quiz_question q ON q.id = qa.question_id AND q.enabled = TRUE
            JOIN course c ON c.id = q.course_id AND c.enabled = TRUE
            WHERE qa.user_id = #{userId} AND qa.submitted_at >= #{start} AND qa.submitted_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT 'EVALUATION' AS stageCode, srl.reviewed_at AS occurredAt
            FROM spaced_review_log srl
            JOIN wrong_question w ON w.id = srl.wrong_question_id
            JOIN quiz_question q ON q.id = w.question_id AND q.enabled = TRUE
            JOIN course c ON c.id = q.course_id AND c.enabled = TRUE
            WHERE srl.user_id = #{userId} AND srl.reviewed_at >= #{start} AND srl.reviewed_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT 'EVALUATION' AS stageCode, wrl.created_at AS occurredAt
            FROM wrong_question_remediation_log wrl
            JOIN quiz_question q ON q.id = wrl.source_question_id AND q.enabled = TRUE
            JOIN course c ON c.id = q.course_id AND c.enabled = TRUE
            WHERE wrl.user_id = #{userId} AND wrl.created_at >= #{start} AND wrl.created_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT 'EVALUATION' AS stageCode, frs.last_reviewed_at AS occurredAt
            FROM flashcard_review_state frs
            JOIN knowledge_point kp ON kp.id = frs.knowledge_point_id AND kp.enabled = TRUE
            JOIN course c ON c.id = kp.course_id AND c.enabled = TRUE
            WHERE frs.user_id = #{userId} AND frs.last_reviewed_at IS NOT NULL
              AND frs.last_reviewed_at >= #{start} AND frs.last_reviewed_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT 'EVALUATION' AS stageCode, cdc2.rediagnosed_at AS occurredAt
            FROM cognitive_diagnosis_cycle cdc2
            JOIN course c ON c.id = cdc2.course_id AND c.enabled = TRUE
            WHERE cdc2.user_id = #{userId} AND cdc2.rediagnosed_at IS NOT NULL
              AND cdc2.rediagnosed_at >= #{start} AND cdc2.rediagnosed_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT 'ELABORATION' AS stageCode, fdr.created_at AS occurredAt
            FROM feynman_diagnosis_record fdr
            JOIN knowledge_point kp ON kp.id = fdr.knowledge_point_id AND kp.enabled = TRUE
            JOIN course c ON c.id = kp.course_id AND c.enabled = TRUE
            WHERE fdr.user_id = #{userId} AND fdr.created_at >= #{start} AND fdr.created_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT 'ELABORATION' AS stageCode, n.updated_at AS occurredAt
            FROM learning_note n
            LEFT JOIN course_study_section s ON s.id = n.section_id
            LEFT JOIN course c1 ON c1.id = s.course_id
            LEFT JOIN knowledge_point kp2 ON kp2.id = n.knowledge_point_id AND kp2.enabled = TRUE
            LEFT JOIN course c2 ON c2.id = kp2.course_id
            WHERE n.user_id = #{userId}
              AND n.updated_at >= #{start} AND n.updated_at < #{end}
              AND (n.section_id IS NULL OR c1.enabled = TRUE)
              AND (n.knowledge_point_id IS NULL OR (kp2.enabled = TRUE AND c2.enabled = TRUE))
              AND (#{courseId} IS NULL OR COALESCE(c1.id, c2.id) = #{courseId})
        ) ev
        ORDER BY ev.occurredAt ASC
        LIMIT 500
        """)
    List<SrlActionRow> srlActionEvents(@Param("userId") Long userId,
                                       @Param("courseId") Long courseId,
                                       @Param("start") LocalDateTime start,
                                       @Param("end") LocalDateTime end);

    record ReadingSummary(Long totalSections, Long completedSections, Long completedInPeriod) { }
    record ChapterSummary(Long chapterId, String chapterName, Long totalSections, Long completedSections, Long completedInPeriod) { }
    record PracticeSummary(Long attempts, Long correct) { }
    record ReviewSummary(Long reviews, Long correct) { }
    record PlanSummary(Long totalTasks, Long completedTasks, Long plannedMinutes, Long completedMinutes) { }
    record DailyPractice(LocalDate day, Long attempts, Long correct) { }
    record DailyReading(LocalDate day, Long completed) { }
    record KnowledgeSummary(Long pointId, String pointName, Double mastery, Double peakMastery,
                            LocalDateTime lastStudiedAt, Long attempts, Long correct, Long dueReviewCount) {
        public KnowledgeSummary(Long pointId, String pointName, Double mastery, Long attempts, Long correct, Long dueReviewCount) {
            this(pointId, pointName, mastery, null, null, attempts, correct, dueReviewCount);
        }
    }
    record WrongRemediationSummary(Long unmasteredCount, Long masteredTotal, Long verifiedCount, Long periodRemediatedCount) { }
    record ErrorTypeItem(String errorType, Long count) { }
    record DiagnosisCycleSummary(Long cycleId, Long courseId, String courseName, String profileType, String status,
                                 Double thresholdScore, Double averageGain, Integer resolvedWeakCount,
                                 String guidanceJson, LocalDateTime updatedAt) { }
    record WrongPortfolioRow(Long wrongId, Long questionId, Long courseId, String courseName, Long pointId,
                             String pointName, String questionType, String stem, Integer wrongCount, String status,
                             LocalDateTime lastWrongAt, String errorType, String rootCause, String conceptContrast,
                             String relatedTriplesJson) { }
    record FeynmanPortfolioRow(Long recordId, Long pointId, String pointName, Long courseId, String courseName,
                               Integer coveredCount, Integer missingCount, Integer misconceptionCount,
                               Double comprehensionScore, LocalDateTime createdAt) { }
    record NotePortfolioRow(Long noteId, String title, String content, String tagsJson, Long courseId,
                            String courseName, Long pointId, String targetName, Long sectionId,
                            LocalDateTime updatedAt) { }
    record BookmarkPortfolioRow(String targetType, Long targetId, String title, Long courseId, String courseName,
                                Long pointId, String pointName, String graphEntity, LocalDateTime createdAt) { }
    record SrlActionRow(String stageCode, LocalDateTime occurredAt) { }
}
