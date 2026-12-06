package edu.wfust.learning.platform.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import edu.wfust.learning.platform.entity.WrongQuestionRemediationLogEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 错题验证式消错凭证 Mapper。
 */
@Mapper
public interface WrongQuestionRemediationLogMapper extends BaseMapper<WrongQuestionRemediationLogEntity> {

    @Select("""
            SELECT * FROM wrong_question_remediation_log
            WHERE user_id = #{userId} AND source_question_id = #{sourceQuestionId}
            ORDER BY created_at DESC, id DESC
            """)
    List<WrongQuestionRemediationLogEntity> findByUserAndSourceQuestion(
            @Param("userId") Long userId,
            @Param("sourceQuestionId") Long sourceQuestionId
    );

    @Select("""
            SELECT * FROM wrong_question_remediation_log
            WHERE user_id = #{userId} AND is_correct = TRUE
            """)
    List<WrongQuestionRemediationLogEntity> findCorrectLogsByUser(@Param("userId") Long userId);
}
