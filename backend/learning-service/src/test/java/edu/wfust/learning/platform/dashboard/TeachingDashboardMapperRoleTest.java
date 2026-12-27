package edu.wfust.learning.platform.dashboard;

import edu.wfust.learning.platform.mapper.TeachingDashboardMapper;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TeachingDashboardMapperRoleTest {

    private String getSelectSql(String methodName, Class<?>... paramTypes) throws NoSuchMethodException {
        Method method = TeachingDashboardMapper.class.getMethod(methodName, paramTypes);
        Select select = method.getAnnotation(Select.class);
        assertThat(select).isNotNull();
        return String.join(" ", select.value());
    }

    @Test
    void overviewSubqueriesEnforceStudentRoleFilterExceptTotalSections() throws Exception {
        String sql = getSelectSql("overview", Long.class, java.time.LocalDateTime.class, java.time.LocalDateTime.class);

        assertThat(sql).contains("sys_user ua ON ua.id=a.user_id AND ua.role='STUDENT'");
        assertThat(sql).contains("sys_user up ON up.id=p.user_id AND up.role='STUDENT'");
        assertThat(sql).contains("sys_user uw ON uw.id=w.user_id AND uw.role='STUDENT'");
        assertThat(sql).contains("sys_user um ON um.id=m.user_id AND um.role='STUDENT'");
        // overview 合并为单次 quiz_attempt 条件聚合扫描（消除重复扫描 3 遍）
        assertThat(sql.split("FROM quiz_attempt", -1)).hasSize(2);
        assertThat(sql).contains("qa.activeLearners AS activeLearners");
        assertThat(sql).contains("qa.attempts AS attempts");
        assertThat(sql).contains("qa.correct AS correct");

        // totalSections 属于课程章节静态总量，不应包含用户过滤
        assertThat(sql).contains("SELECT COUNT(*) FROM course_study_section s JOIN course c3 ON c3.id=s.course_id AND c3.enabled=TRUE");
    }

    @Test
    void dailyPracticeAndReadingEnforceStudentRoleFilter() throws Exception {
        String practiceSql = getSelectSql("dailyPractice", Long.class, java.time.LocalDateTime.class, java.time.LocalDateTime.class);
        assertThat(practiceSql).contains("sys_user u ON u.id=a.user_id AND u.role='STUDENT'");

        String readingSql = getSelectSql("dailyReading", Long.class, java.time.LocalDateTime.class, java.time.LocalDateTime.class);
        assertThat(readingSql).contains("sys_user u ON u.id=p.user_id AND u.role='STUDENT'");
    }

    @Test
    void weakPointsEnforcesStudentRoleFilterOnMastery() throws Exception {
        String weakSql = getSelectSql("weakPoints", Long.class);
        assertThat(weakSql).contains("SELECT m.* FROM knowledge_mastery m JOIN sys_user u ON u.id=m.user_id AND u.role='STUDENT'");
    }

    @Test
    void aggregateDtosDoNotExposeUserIdentityFields() {
        List<Class<?>> dtos = List.of(
                TeachingDashboardMapper.Overview.class,
                TeachingDashboardMapper.DailyPractice.class,
                TeachingDashboardMapper.DailyReading.class,
                TeachingDashboardMapper.WeakPoint.class,
                TeachingDashboardMapper.CommonMistake.class
        );

        for (Class<?> dto : dtos) {
            assertThat(dto.isRecord()).isTrue();
            RecordComponent[] components = dto.getRecordComponents();
            List<String> names = Arrays.stream(components).map(RecordComponent::getName).toList();
            assertThat(names)
                    .doesNotContain("userId", "user_id", "username", "userName", "studentId", "studentName");
        }
    }

    @Test
    void commonMistakesComputesStudentModeAggregationNotLatestSingleRow() throws Exception {
        String sql = getSelectSql("commonMistakes", Long.class);
        assertThat(sql).contains("sys_user u ON u.id = w.user_id AND u.role = 'STUDENT'");
        assertThat(sql).contains("sys_user u_opt ON u_opt.id = a_opt.user_id AND u_opt.role = 'STUDENT'");
        assertThat(sql).contains("sys_user u_err ON u_err.id = a_err.user_id AND u_err.role = 'STUDENT'");
        assertThat(sql).contains("sys_user u1 ON u1.id = a1.user_id AND u1.role = 'STUDENT'");
        assertThat(sql).contains("sys_user u2 ON u2.id = a2.user_id AND u2.role = 'STUDENT'");
        assertThat(sql).contains("GROUP BY a_opt.last_wrong_option");
        assertThat(sql).contains("GROUP BY a_err.error_type");
    }
}
