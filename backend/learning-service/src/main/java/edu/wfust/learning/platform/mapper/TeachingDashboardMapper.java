package edu.wfust.learning.platform.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface TeachingDashboardMapper {
    @Select("SELECT default_days FROM teaching_dashboard_config WHERE course_id=#{courseId} AND enabled=TRUE")
    Integer defaultDays(@Param("courseId") Long courseId);

    @Select("""
        SELECT
          qa.activeLearners AS activeLearners,
          (SELECT COUNT(*) FROM course_study_section s JOIN course c3 ON c3.id=s.course_id AND c3.enabled=TRUE WHERE #{courseId} IS NULL OR c3.id=#{courseId}) AS totalSections,
          (SELECT COUNT(*) FROM course_study_progress p JOIN sys_user up ON up.id=p.user_id AND up.role='STUDENT' JOIN course_study_section s2 ON s2.id=p.section_id JOIN course c4 ON c4.id=s2.course_id AND c4.enabled=TRUE WHERE p.completed=TRUE AND p.updated_at>=#{start} AND p.updated_at<#{end} AND (#{courseId} IS NULL OR c4.id=#{courseId})) AS completedReads,
          qa.attempts AS attempts,
          qa.correct AS correct,
          (SELECT COUNT(*) FROM wrong_question w JOIN sys_user uw ON uw.id=w.user_id AND uw.role='STUDENT' JOIN quiz_question q4 ON q4.id=w.question_id AND q4.enabled=TRUE JOIN course c7 ON c7.id=q4.course_id AND c7.enabled=TRUE WHERE w.status<>'MASTERED' AND (#{courseId} IS NULL OR c7.id=#{courseId})) AS openWrong,
          (SELECT COALESCE(AVG(m.mastery_score),0) FROM knowledge_mastery m JOIN sys_user um ON um.id=m.user_id AND um.role='STUDENT' JOIN knowledge_point kp ON kp.id=m.knowledge_point_id AND kp.enabled=TRUE JOIN course c8 ON c8.id=kp.course_id AND c8.enabled=TRUE WHERE (#{courseId} IS NULL OR c8.id=#{courseId})) AS averageMastery
        FROM (
          SELECT COUNT(DISTINCT a.user_id) AS activeLearners,
                 COUNT(*) AS attempts,
                 COALESCE(SUM(CASE WHEN a.is_correct=TRUE THEN 1 ELSE 0 END),0) AS correct
          FROM quiz_attempt a
          JOIN sys_user ua ON ua.id=a.user_id AND ua.role='STUDENT'
          JOIN quiz_question q ON q.id=a.question_id
          JOIN course c2 ON c2.id=q.course_id AND c2.enabled=TRUE
          WHERE a.submitted_at>=#{start} AND a.submitted_at<#{end} AND (#{courseId} IS NULL OR c2.id=#{courseId})
        ) qa
        """)
    Overview overview(@Param("courseId") Long courseId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
        SELECT DATE(a.submitted_at) AS day,COUNT(DISTINCT a.user_id) AS activeLearners,COUNT(*) AS attempts,
               COALESCE(SUM(CASE WHEN a.is_correct=TRUE THEN 1 ELSE 0 END),0) AS correct
        FROM quiz_attempt a JOIN sys_user u ON u.id=a.user_id AND u.role='STUDENT' JOIN quiz_question q ON q.id=a.question_id JOIN course c ON c.id=q.course_id AND c.enabled=TRUE
        WHERE a.submitted_at>=#{start} AND a.submitted_at<#{end} AND (#{courseId} IS NULL OR c.id=#{courseId})
        GROUP BY DATE(a.submitted_at) ORDER BY day
        """)
    List<DailyPractice> dailyPractice(@Param("courseId") Long courseId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
        SELECT DATE(p.updated_at) AS day,COUNT(*) AS completedReads
        FROM course_study_progress p JOIN sys_user u ON u.id=p.user_id AND u.role='STUDENT' JOIN course_study_section s ON s.id=p.section_id JOIN course c ON c.id=s.course_id AND c.enabled=TRUE
        WHERE p.completed=TRUE AND p.updated_at>=#{start} AND p.updated_at<#{end} AND (#{courseId} IS NULL OR c.id=#{courseId})
        GROUP BY DATE(p.updated_at) ORDER BY day
        """)
    List<DailyReading> dailyReading(@Param("courseId") Long courseId, @Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    @Select("""
        SELECT kp.id AS pointId,kp.name AS pointName,COALESCE(AVG(m.mastery_score),0) AS averageMastery,
               COALESCE(SUM(m.attempt_count),0) AS attempts,COUNT(DISTINCT m.user_id) AS learners
        FROM knowledge_point kp JOIN course c ON c.id=kp.course_id AND c.enabled=TRUE
        LEFT JOIN (SELECT m.* FROM knowledge_mastery m JOIN sys_user u ON u.id=m.user_id AND u.role='STUDENT') m ON m.knowledge_point_id=kp.id
        WHERE kp.enabled=TRUE AND (#{courseId} IS NULL OR c.id=#{courseId})
        GROUP BY kp.id,kp.name,kp.sort_order,c.id ORDER BY averageMastery ASC,attempts ASC,kp.id ASC LIMIT 10
        """)
    List<WeakPoint> weakPoints(@Param("courseId") Long courseId);

    @Select("""
        SELECT q.id AS questionId,
               q.stem AS questionStem,
               q.course_id AS courseId,
               kp.id AS knowledgePointId,
               COALESCE(kp.name, '课程核心基础') AS knowledgePointName,
               top_w.wrongLearners AS wrongLearners,
               top_w.totalWrongCount AS totalWrongCount,
               COALESCE((
                   SELECT a_opt.last_wrong_option
                   FROM wrong_question_analysis a_opt
                   JOIN sys_user u_opt ON u_opt.id = a_opt.user_id AND u_opt.role = 'STUDENT'
                   WHERE a_opt.question_id = top_w.questionId
                     AND a_opt.last_wrong_option IS NOT NULL
                     AND a_opt.last_wrong_option <> ''
                   GROUP BY a_opt.last_wrong_option
                   ORDER BY COUNT(*) DESC, MAX(a_opt.updated_at) DESC, a_opt.last_wrong_option ASC
                   LIMIT 1
               ), '') AS topWrongOption,
               COALESCE(a.error_type, (
                   SELECT a_err.error_type
                   FROM wrong_question_analysis a_err
                   JOIN sys_user u_err ON u_err.id = a_err.user_id AND u_err.role = 'STUDENT'
                   WHERE a_err.question_id = top_w.questionId
                     AND a_err.error_type IS NOT NULL
                     AND a_err.error_type <> ''
                   GROUP BY a_err.error_type
                   ORDER BY COUNT(*) DESC, MAX(a_err.updated_at) DESC, a_err.error_type ASC
                   LIMIT 1
               ), '概念混淆') AS commonErrorType,
               COALESCE(a.root_cause, q.explanation) AS commonRootCause,
               COALESCE(a.related_triples_json, '[]') AS relatedTriplesJson
        FROM (
            SELECT w.question_id AS questionId,
                   COUNT(DISTINCT w.user_id) AS wrongLearners,
                   COALESCE(SUM(w.wrong_count), 0) AS totalWrongCount
            FROM wrong_question w
            JOIN sys_user u ON u.id = w.user_id AND u.role = 'STUDENT'
            JOIN quiz_question q2 ON q2.id = w.question_id AND q2.enabled = TRUE
            JOIN course c2 ON c2.id = q2.course_id AND c2.enabled = TRUE
            WHERE (#{courseId} IS NULL OR c2.id = #{courseId})
            GROUP BY w.question_id
            ORDER BY totalWrongCount DESC, wrongLearners DESC, w.question_id ASC
            LIMIT 6
        ) top_w
        JOIN quiz_question q ON q.id = top_w.questionId
        LEFT JOIN knowledge_point kp ON kp.id = q.knowledge_point_id
        LEFT JOIN (
            SELECT ranked.id, ranked.question_id, ranked.error_type, ranked.root_cause, ranked.related_triples_json
            FROM (
                SELECT a1.id, a1.question_id, a1.error_type, a1.root_cause, a1.related_triples_json,
                       ROW_NUMBER() OVER (
                           PARTITION BY a1.question_id
                           ORDER BY COALESCE(ec.cnt, 0) DESC, a1.updated_at DESC, a1.id DESC
                       ) AS rn
                FROM wrong_question_analysis a1
                JOIN sys_user u1 ON u1.id = a1.user_id AND u1.role = 'STUDENT'
                LEFT JOIN (
                    SELECT a2.question_id, a2.error_type, COUNT(*) AS cnt
                    FROM wrong_question_analysis a2
                    JOIN sys_user u2 ON u2.id = a2.user_id AND u2.role = 'STUDENT'
                    GROUP BY a2.question_id, a2.error_type
                ) ec ON ec.question_id = a1.question_id AND ec.error_type = a1.error_type
            ) ranked
            WHERE ranked.rn = 1
        ) a ON a.question_id = top_w.questionId
        ORDER BY top_w.totalWrongCount DESC, top_w.wrongLearners DESC, q.id ASC
        """)
    List<CommonMistake> commonMistakes(@Param("courseId") Long courseId);

    @Select("""
        SELECT kp.id AS pointId,
               m.mastery_score AS masteryScore,
               m.peak_mastery AS peakMastery,
               m.last_studied_at AS lastStudiedAt
        FROM knowledge_mastery m
        JOIN sys_user u ON u.id = m.user_id AND u.role = 'STUDENT'
        JOIN knowledge_point kp ON kp.id = m.knowledge_point_id AND kp.enabled = TRUE
        JOIN course c ON c.id = kp.course_id AND c.enabled = TRUE
        WHERE (#{courseId} IS NULL OR c.id = #{courseId})
        """)
    List<StudentMasteryRow> studentMasteryRows(@Param("courseId") Long courseId);

    @Select("""
        SELECT ev.userId AS userId, ev.stageCode AS stageCode, ev.occurredAt AS occurredAt
        FROM (
            SELECT p.user_id AS userId, 'PLANNING' AS stageCode, p.created_at AS occurredAt
            FROM daily_study_plan p
            JOIN sys_user u ON u.id = p.user_id AND u.role = 'STUDENT'
            WHERE p.created_at >= #{start} AND p.created_at < #{end}

            UNION ALL
            SELECT cdc.user_id AS userId, 'PLANNING' AS stageCode, cdc.created_at AS occurredAt
            FROM cognitive_diagnosis_cycle cdc
            JOIN sys_user u ON u.id = cdc.user_id AND u.role = 'STUDENT'
            JOIN course c ON c.id = cdc.course_id AND c.enabled = TRUE
            WHERE cdc.created_at >= #{start} AND cdc.created_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT sp.user_id AS userId, 'READING' AS stageCode, sp.updated_at AS occurredAt
            FROM course_study_progress sp
            JOIN sys_user u ON u.id = sp.user_id AND u.role = 'STUDENT'
            JOIN course_study_section s ON s.id = sp.section_id
            JOIN course c ON c.id = s.course_id AND c.enabled = TRUE
            WHERE sp.completed = TRUE AND sp.updated_at >= #{start} AND sp.updated_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT ses.user_id AS userId, 'AI_SCAFFOLD' AS stageCode, m.created_at AS occurredAt
            FROM ai_message m
            JOIN ai_session ses ON ses.id = m.session_id
            JOIN sys_user u ON u.id = ses.user_id AND u.role = 'STUDENT'
            WHERE m.role = 'USER' AND m.created_at >= #{start} AND m.created_at < #{end}

            UNION ALL
            SELECT qa.user_id AS userId, 'MONITORING' AS stageCode, qa.submitted_at AS occurredAt
            FROM quiz_attempt qa
            JOIN sys_user u ON u.id = qa.user_id AND u.role = 'STUDENT'
            JOIN quiz_question q ON q.id = qa.question_id AND q.enabled = TRUE
            JOIN course c ON c.id = q.course_id AND c.enabled = TRUE
            WHERE qa.submitted_at >= #{start} AND qa.submitted_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT srl.user_id AS userId, 'EVALUATION' AS stageCode, srl.reviewed_at AS occurredAt
            FROM spaced_review_log srl
            JOIN sys_user u ON u.id = srl.user_id AND u.role = 'STUDENT'
            JOIN wrong_question w ON w.id = srl.wrong_question_id
            JOIN quiz_question q ON q.id = w.question_id AND q.enabled = TRUE
            JOIN course c ON c.id = q.course_id AND c.enabled = TRUE
            WHERE srl.reviewed_at >= #{start} AND srl.reviewed_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT wrl.user_id AS userId, 'EVALUATION' AS stageCode, wrl.created_at AS occurredAt
            FROM wrong_question_remediation_log wrl
            JOIN sys_user u ON u.id = wrl.user_id AND u.role = 'STUDENT'
            JOIN quiz_question q ON q.id = wrl.source_question_id AND q.enabled = TRUE
            JOIN course c ON c.id = q.course_id AND c.enabled = TRUE
            WHERE wrl.created_at >= #{start} AND wrl.created_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT frs.user_id AS userId, 'EVALUATION' AS stageCode, frs.last_reviewed_at AS occurredAt
            FROM flashcard_review_state frs
            JOIN sys_user u ON u.id = frs.user_id AND u.role = 'STUDENT'
            JOIN knowledge_point kp ON kp.id = frs.knowledge_point_id AND kp.enabled = TRUE
            JOIN course c ON c.id = kp.course_id AND c.enabled = TRUE
            WHERE frs.last_reviewed_at IS NOT NULL
              AND frs.last_reviewed_at >= #{start} AND frs.last_reviewed_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT cdc2.user_id AS userId, 'EVALUATION' AS stageCode, cdc2.rediagnosed_at AS occurredAt
            FROM cognitive_diagnosis_cycle cdc2
            JOIN sys_user u ON u.id = cdc2.user_id AND u.role = 'STUDENT'
            JOIN course c ON c.id = cdc2.course_id AND c.enabled = TRUE
            WHERE cdc2.rediagnosed_at IS NOT NULL
              AND cdc2.rediagnosed_at >= #{start} AND cdc2.rediagnosed_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT fdr.user_id AS userId, 'ELABORATION' AS stageCode, fdr.created_at AS occurredAt
            FROM feynman_diagnosis_record fdr
            JOIN sys_user u ON u.id = fdr.user_id AND u.role = 'STUDENT'
            JOIN knowledge_point kp ON kp.id = fdr.knowledge_point_id AND kp.enabled = TRUE
            JOIN course c ON c.id = kp.course_id AND c.enabled = TRUE
            WHERE fdr.created_at >= #{start} AND fdr.created_at < #{end}
              AND (#{courseId} IS NULL OR c.id = #{courseId})

            UNION ALL
            SELECT n.user_id AS userId, 'ELABORATION' AS stageCode, n.updated_at AS occurredAt
            FROM learning_note n
            JOIN sys_user u ON u.id = n.user_id AND u.role = 'STUDENT'
            LEFT JOIN course_study_section s ON s.id = n.section_id
            LEFT JOIN course c1 ON c1.id = s.course_id
            LEFT JOIN knowledge_point kp2 ON kp2.id = n.knowledge_point_id AND kp2.enabled = TRUE
            LEFT JOIN course c2 ON c2.id = kp2.course_id
            WHERE n.updated_at >= #{start} AND n.updated_at < #{end}
              AND (n.section_id IS NULL OR c1.enabled = TRUE)
              AND (n.knowledge_point_id IS NULL OR (kp2.enabled = TRUE AND c2.enabled = TRUE))
              AND (#{courseId} IS NULL OR COALESCE(c1.id, c2.id) = #{courseId})
        ) ev
        ORDER BY ev.userId ASC, ev.occurredAt ASC
        LIMIT 5000
        """)
    List<CohortSrlEventRow> recentStudentSrlEvents(@Param("courseId") Long courseId,
                                                   @Param("start") LocalDateTime start,
                                                   @Param("end") LocalDateTime end);

    @Select("""
        SELECT kp.id AS pointId, kp.prerequisites_json AS prerequisitesJson
        FROM knowledge_point kp
        JOIN course c ON c.id = kp.course_id AND c.enabled = TRUE
        WHERE kp.enabled = TRUE AND (#{courseId} IS NULL OR c.id = #{courseId})
        """)
    List<PointPrerequisiteRow> pointPrerequisites(@Param("courseId") Long courseId);

    record Overview(Long activeLearners,Long totalSections,Long completedReads,Long attempts,Long correct,Long openWrong,Double averageMastery) { }
    record DailyPractice(LocalDate day,Long activeLearners,Long attempts,Long correct) { }
    record DailyReading(LocalDate day,Long completedReads) { }
    record WeakPoint(Long pointId,String pointName,Double averageMastery,Long attempts,Long learners) { }
    record PointPrerequisiteRow(Long pointId,String prerequisitesJson) { }
    record StudentMasteryRow(Long pointId,Double masteryScore,Double peakMastery,LocalDateTime lastStudiedAt) { }
    record CommonMistake(Long questionId,String questionStem,Long courseId,Long knowledgePointId,String knowledgePointName,Long wrongLearners,Long totalWrongCount,String topWrongOption,String commonErrorType,String commonRootCause,String relatedTriplesJson) { }
    record CohortSrlEventRow(Long userId, String stageCode, LocalDateTime occurredAt) { }
}

