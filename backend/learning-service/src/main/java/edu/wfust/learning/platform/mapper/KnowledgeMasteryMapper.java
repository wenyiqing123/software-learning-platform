package edu.wfust.learning.platform.mapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
@Mapper public interface KnowledgeMasteryMapper extends BaseMapper<KnowledgeMasteryEntity> {
    @Select("SELECT COALESCE(AVG(m.mastery_score), 0) FROM knowledge_mastery m JOIN knowledge_point kp ON kp.id = m.knowledge_point_id AND kp.enabled = TRUE JOIN course c ON c.id = kp.course_id AND c.enabled = TRUE WHERE m.user_id = #{userId}") double averageForUser(Long userId);
    @Insert("INSERT INTO knowledge_mastery (user_id, knowledge_point_id, mastery_score, peak_mastery, attempt_count, correct_count, last_studied_at) " +
            "VALUES (#{userId}, #{pointId}, CASE WHEN #{correct} THEN 100.00 ELSE 0.00 END, CASE WHEN #{correct} THEN 100.00 ELSE 0.00 END, 1, CASE WHEN #{correct} THEN 1 ELSE 0 END, CURRENT_TIMESTAMP(6)) " +
            "ON DUPLICATE KEY UPDATE attempt_count = attempt_count + 1, " +
            "correct_count = correct_count + CASE WHEN #{correct} THEN 1 ELSE 0 END, " +
            "mastery_score = ROUND(correct_count * 100.0 / attempt_count, 2), " +
            "peak_mastery = GREATEST(COALESCE(peak_mastery, 0.00), mastery_score), " +
            "last_studied_at = CURRENT_TIMESTAMP(6)")
    int recordAttempt(@Param("userId") Long userId, @Param("pointId") Long pointId, @Param("correct") boolean correct);
}
