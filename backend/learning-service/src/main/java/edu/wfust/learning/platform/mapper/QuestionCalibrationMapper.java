package edu.wfust.learning.platform.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * EduCAT 题库实证心理测量学标定只读聚合与难度回写 Mapper（零 Flyway 新增迁移）。
 */
@Mapper
public interface QuestionCalibrationMapper {
    @Select({
        "<script>",
        "SELECT q.id AS questionId, q.course_id AS courseId, q.stem AS stem,",
        "       COALESCE(q.difficulty, 3) AS difficulty, kp.name AS knowledgePointName",
        "FROM quiz_question q",
        "JOIN course c ON c.id = q.course_id AND c.enabled = TRUE",
        "LEFT JOIN knowledge_point kp ON kp.id = q.knowledge_point_id",
        "WHERE q.enabled = TRUE",
        "<if test='courseId != null'> AND q.course_id = #{courseId}</if>",
        "ORDER BY q.id ASC",
        "</script>"
    })
    List<QuestionRow> findQuestions(@Param("courseId") Long courseId);

    @Select({
        "<script>",
        "SELECT a.question_id AS questionId, a.user_id AS userId, a.is_correct AS correct",
        "FROM quiz_attempt a",
        "JOIN quiz_question q ON q.id = a.question_id AND q.enabled = TRUE",
        "JOIN course c ON c.id = q.course_id AND c.enabled = TRUE",
        "WHERE 1 = 1",
        "<if test='courseId != null'> AND q.course_id = #{courseId}</if>",
        "ORDER BY a.submitted_at DESC",
        "LIMIT 20000",
        "</script>"
    })
    List<AttemptRow> findRecentAttempts(@Param("courseId") Long courseId);

    @Update("UPDATE quiz_question SET difficulty = #{difficulty} WHERE id = #{questionId} AND enabled = TRUE")
    int updateDifficulty(@Param("questionId") long questionId, @Param("difficulty") int difficulty);

    record QuestionRow(Long questionId, Long courseId, String stem, Integer difficulty, String knowledgePointName) { }
    record AttemptRow(Long questionId, Long userId, Boolean correct) { }
}
