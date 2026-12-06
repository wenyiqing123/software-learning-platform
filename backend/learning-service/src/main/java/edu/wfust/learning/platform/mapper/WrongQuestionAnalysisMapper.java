package edu.wfust.learning.platform.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import edu.wfust.learning.platform.entity.WrongQuestionAnalysisEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 错题 AI 归因分析缓存 Mapper。
 */
@Mapper
public interface WrongQuestionAnalysisMapper extends BaseMapper<WrongQuestionAnalysisEntity> {

    @Select("""
            SELECT * FROM wrong_question_analysis
            WHERE user_id = #{userId} AND question_id = #{questionId} AND last_wrong_option = #{lastWrongOption}
            LIMIT 1
            """)
    WrongQuestionAnalysisEntity findByUserQuestionOption(
            @Param("userId") Long userId,
            @Param("questionId") Long questionId,
            @Param("lastWrongOption") String lastWrongOption
    );

    @Select("""
            SELECT * FROM wrong_question_analysis
            WHERE user_id = #{userId} AND question_id = #{questionId}
            ORDER BY updated_at DESC, id DESC
            LIMIT 1
            """)
    WrongQuestionAnalysisEntity findLatestByUserQuestion(
            @Param("userId") Long userId,
            @Param("questionId") Long questionId
    );

    @Select("""
            SELECT DISTINCT question_id FROM wrong_question_analysis
            WHERE user_id = #{userId}
            """)
    List<Long> findAnalyzedQuestionIds(@Param("userId") Long userId);

    @Select("""
            SELECT a.error_type AS errorType, COUNT(*) AS cnt
            FROM wrong_question w
            JOIN quiz_question q ON q.id = w.question_id AND q.enabled = TRUE
            JOIN wrong_question_analysis a ON a.user_id = w.user_id AND a.question_id = w.question_id
            WHERE w.user_id = #{userId} AND w.status <> 'MASTERED'
              AND (#{courseId} IS NULL OR q.course_id = #{courseId})
            GROUP BY a.error_type
            ORDER BY cnt DESC, a.error_type ASC
            LIMIT 4
            """)
    List<ErrorTypeCount> findRecentUnmasteredErrorTypes(
            @Param("userId") Long userId,
            @Param("courseId") Long courseId
    );

    record ErrorTypeCount(String errorType, Long cnt) { }
}
