package edu.wfust.learning.platform.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import edu.wfust.learning.platform.entity.CognitiveDiagnosisCycleEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface CognitiveDiagnosisCycleMapper extends BaseMapper<CognitiveDiagnosisCycleEntity> {
    @Update("""
        UPDATE cognitive_diagnosis_cycle
        SET status = 'SUPERSEDED', updated_at = CURRENT_TIMESTAMP(6)
        WHERE user_id = #{userId} AND course_id = #{courseId} AND status = 'ACTIVE'
        """)
    int supersedeActiveCycles(@Param("userId") long userId, @Param("courseId") long courseId);
}
