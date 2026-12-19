package edu.wfust.learning.platform.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 认知诊断与个性化路径闭环聚合查询 Mapper（兼容 MySQL 8 ONLY_FULL_GROUP_BY 与 H2）。
 */
@Mapper
public interface CognitiveDiagnosisMapper {
    @Select("""
        SELECT q.knowledge_point_id AS knowledgePointId,
               q.difficulty AS difficulty,
               COUNT(*) AS totalCount,
               COALESCE(SUM(CASE WHEN a.is_correct = TRUE THEN 1 ELSE 0 END), 0) AS correctCount,
               MAX(a.submitted_at) AS latestSubmittedAt
        FROM quiz_attempt a
        JOIN quiz_question q ON q.id = a.question_id AND q.enabled = TRUE
        WHERE a.user_id = #{userId}
          AND q.course_id = #{courseId}
          AND q.knowledge_point_id IS NOT NULL
        GROUP BY q.knowledge_point_id, q.difficulty
        """)
    List<DifficultyAttemptRow> difficultyAttemptsByUser(@Param("userId") long userId, @Param("courseId") long courseId);

    @Select("""
        SELECT r.knowledge_point_id AS knowledgePointId,
               r.covered_count AS coveredCount,
               r.missing_count AS missingCount,
               r.misconception_count AS misconceptionCount,
               r.comprehension_score AS comprehensionScore,
               r.created_at AS createdAt
        FROM feynman_diagnosis_record r
        JOIN (
            SELECT f.knowledge_point_id, MAX(f.id) AS latest_id
            FROM feynman_diagnosis_record f
            JOIN knowledge_point kp ON kp.id = f.knowledge_point_id AND kp.enabled = TRUE
            WHERE f.user_id = #{userId}
              AND (#{courseId} IS NULL OR kp.course_id = #{courseId})
            GROUP BY f.knowledge_point_id
        ) latest ON latest.latest_id = r.id
        """)
    List<LatestFeynmanRow> latestFeynmanByUser(@Param("userId") long userId, @Param("courseId") Long courseId);

    @Select("""
        SELECT sec.knowledge_point_id AS knowledgePointId,
               sec.id AS sectionId,
               sec.title AS sectionTitle,
               COALESCE(prog.completed, FALSE) AS sectionCompleted,
               ml.id AS microLessonId,
               ml.title AS microLessonTitle
        FROM course_study_section sec
        LEFT JOIN course_study_progress prog ON prog.section_id = sec.id AND prog.user_id = #{userId}
        LEFT JOIN (
            SELECT d.section_id, MAX(d.id) AS latest_id
            FROM micro_lesson_draft d
            WHERE d.course_id = #{courseId} AND d.status = 'PUBLISHED'
            GROUP BY d.section_id
        ) pub ON pub.section_id = sec.id
        LEFT JOIN micro_lesson_draft ml ON ml.id = pub.latest_id
        WHERE sec.course_id = #{courseId}
        """)
    List<SectionResourceRow> sectionResourcesByCourse(@Param("courseId") long courseId, @Param("userId") long userId);

    @Select("""
        SELECT sec.knowledge_point_id AS knowledgePointId,
               sec.id AS sectionId,
               sec.title AS sectionTitle,
               COALESCE(prog.completed, FALSE) AS sectionCompleted,
               ml.id AS microLessonId,
               ml.title AS microLessonTitle
        FROM course_study_section sec
        JOIN course c ON c.id = sec.course_id AND c.enabled = TRUE
        LEFT JOIN course_study_progress prog ON prog.section_id = sec.id AND prog.user_id = #{userId}
        LEFT JOIN (
            SELECT d.section_id, MAX(d.id) AS latest_id
            FROM micro_lesson_draft d
            WHERE d.status = 'PUBLISHED'
            GROUP BY d.section_id
        ) pub ON pub.section_id = sec.id
        LEFT JOIN micro_lesson_draft ml ON ml.id = pub.latest_id
        ORDER BY sec.course_id, sec.id
        """)
    List<SectionResourceRow> sectionResourcesByUser(@Param("userId") long userId);

    @Select("""
        SELECT ch.id AS chapterId,
               ch.name AS chapterName,
               COALESCE(ch.sort_order, 0) AS sortOrder
        FROM course_chapter ch
        WHERE ch.course_id = #{courseId}
        ORDER BY COALESCE(ch.sort_order, 0), ch.id
        """)
    List<CourseChapterRow> courseChaptersByCourse(@Param("courseId") long courseId);

    @Select("""
        SELECT fr.knowledge_point_id AS knowledgePointId,
               COALESCE(fr.review_count, 0) AS reviewCount,
               CASE WHEN fr.next_due_at IS NULL OR fr.next_due_at <= #{now} THEN TRUE ELSE FALSE END AS due
        FROM flashcard_review_state fr
        JOIN knowledge_point kp ON kp.id = fr.knowledge_point_id AND kp.enabled = TRUE
        WHERE fr.user_id = #{userId} AND kp.course_id = #{courseId}
        """)
    List<FlashcardStateRow> flashcardStatesByUser(
            @Param("userId") long userId,
            @Param("courseId") long courseId,
            @Param("now") LocalDateTime now
    );

    @Select("""
        SELECT q.knowledge_point_id AS knowledgePointId, COUNT(*) AS errorCount
        FROM quiz_attempt a
        JOIN quiz_question q ON q.id = a.question_id AND q.enabled = TRUE
        WHERE a.user_id = #{userId}
          AND q.course_id = #{courseId}
          AND q.knowledge_point_id IS NOT NULL
          AND COALESCE(q.difficulty, 2) >= 3
          AND a.is_correct = FALSE
        GROUP BY q.knowledge_point_id
        """)
    List<HighDifficultyErrorRow> highDifficultyErrorsByUser(@Param("userId") long userId, @Param("courseId") long courseId);

    @Select("""
        SELECT c.profile_type AS profileType, COUNT(*) AS learnerCount
        FROM cognitive_diagnosis_cycle c
        JOIN (
            SELECT cy.user_id, MAX(cy.id) AS latest_id
            FROM cognitive_diagnosis_cycle cy
            JOIN sys_user u ON u.id = cy.user_id AND u.role = 'STUDENT'
            JOIN course co ON co.id = cy.course_id AND co.enabled = TRUE
            WHERE (#{courseId} IS NULL OR cy.course_id = #{courseId})
            GROUP BY cy.user_id
        ) latest ON latest.latest_id = c.id
        GROUP BY c.profile_type
        ORDER BY learnerCount DESC, c.profile_type ASC
        """)
    List<ProfileCountRow> profileDistribution(@Param("courseId") Long courseId);

    @Select("""
        SELECT COUNT(*) AS completedCycles,
               COALESCE(AVG(c.average_gain), 0) AS averageGain,
               COALESCE(SUM(c.resolved_weak_count), 0) AS totalResolvedWeakPoints
        FROM cognitive_diagnosis_cycle c
        JOIN sys_user u ON u.id = c.user_id AND u.role = 'STUDENT'
        JOIN course co ON co.id = c.course_id AND co.enabled = TRUE
        WHERE c.status = 'COMPLETED'
          AND (#{courseId} IS NULL OR c.course_id = #{courseId})
        """)
    CycleGainRow cycleGainSummary(@Param("courseId") Long courseId);

    @Select("""
        SELECT COUNT(*) AS completedCycles,
               COALESCE(SUM(c.resolved_weak_count), 0) AS resolvedWeakPoints,
               COALESCE(AVG(c.average_gain), 0) AS averageGain
        FROM cognitive_diagnosis_cycle c
        JOIN course co ON co.id = c.course_id AND co.enabled = TRUE
        WHERE c.user_id = #{userId}
          AND c.status = 'COMPLETED'
          AND (#{courseId} IS NULL OR c.course_id = #{courseId})
        """)
    StudentClosureRow studentClosureSummary(@Param("userId") long userId, @Param("courseId") Long courseId);

    record DifficultyAttemptRow(Long knowledgePointId, Integer difficulty, Long totalCount, Long correctCount,
                                LocalDateTime latestSubmittedAt) {
        public DifficultyAttemptRow(Long knowledgePointId, Integer difficulty, Long totalCount, Long correctCount) {
            this(knowledgePointId, difficulty, totalCount, correctCount, null);
        }
    }
    record LatestFeynmanRow(Long knowledgePointId, Integer coveredCount, Integer missingCount,
                            Integer misconceptionCount, Double comprehensionScore, LocalDateTime createdAt) { }
    record SectionResourceRow(Long knowledgePointId, Long sectionId, String sectionTitle, Boolean sectionCompleted,
                              Long microLessonId, String microLessonTitle) { }
    record CourseChapterRow(Long chapterId, String chapterName, Integer sortOrder) { }
    record FlashcardStateRow(Long knowledgePointId, Integer reviewCount, Boolean due) { }
    record HighDifficultyErrorRow(Long knowledgePointId, Long errorCount) { }
    record ProfileCountRow(String profileType, Long learnerCount) { }
    record CycleGainRow(Long completedCycles, Double averageGain, Long totalResolvedWeakPoints) { }
    record StudentClosureRow(Long completedCycles, Long resolvedWeakPoints, Double averageGain) { }
}
