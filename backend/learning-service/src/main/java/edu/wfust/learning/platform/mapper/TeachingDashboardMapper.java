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

    record Overview(Long activeLearners,Long totalSections,Long completedReads,Long attempts,Long correct,Long openWrong,Double averageMastery) { }
    record DailyPractice(LocalDate day,Long activeLearners,Long attempts,Long correct) { }
    record DailyReading(LocalDate day,Long completedReads) { }
    record WeakPoint(Long pointId,String pointName,Double averageMastery,Long attempts,Long learners) { }
    record StudentMasteryRow(Long pointId,Double masteryScore,Double peakMastery,LocalDateTime lastStudiedAt) { }
    record CommonMistake(Long questionId,String questionStem,Long courseId,Long knowledgePointId,String knowledgePointName,Long wrongLearners,Long totalWrongCount,String topWrongOption,String commonErrorType,String commonRootCause,String relatedTriplesJson) { }
}

