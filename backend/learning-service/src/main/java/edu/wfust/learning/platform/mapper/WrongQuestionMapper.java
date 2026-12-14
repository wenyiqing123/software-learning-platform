package edu.wfust.learning.platform.mapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;
import java.util.Map;
@Mapper public interface WrongQuestionMapper extends BaseMapper<WrongQuestionEntity> {
    @Select("SELECT COUNT(*) FROM wrong_question w JOIN quiz_question q ON q.id = w.question_id AND q.enabled = TRUE JOIN course c ON c.id = q.course_id AND c.enabled = TRUE WHERE w.user_id = #{userId} AND w.status <> 'MASTERED'") long countOpenForUser(Long userId);
    @Select("SELECT q.knowledge_point_id AS knowledgePointId, SUM(w.wrong_count) AS wrongCount FROM wrong_question w JOIN quiz_question q ON q.id = w.question_id AND q.enabled = TRUE JOIN course c ON c.id = q.course_id AND c.enabled = TRUE WHERE w.user_id = #{userId} AND w.status <> 'MASTERED' AND q.knowledge_point_id IS NOT NULL GROUP BY q.knowledge_point_id")
    List<Map<String, Object>> countByKnowledgePoint(Long userId);
    @Select("SELECT * FROM wrong_question WHERE user_id = #{userId} AND question_id = #{questionId} LIMIT 1 FOR UPDATE")
    WrongQuestionEntity findOwnedForUpdate(@Param("userId") Long userId, @Param("questionId") Long questionId);
}
