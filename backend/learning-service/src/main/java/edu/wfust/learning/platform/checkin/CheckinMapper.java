package edu.wfust.learning.platform.checkin;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 每日签到账户、签到日志与徽章数据访问层（兼容 MySQL 8 与 H2 MySQL 模式）。
 */
@Mapper
public interface CheckinMapper {
    @Select("""
            SELECT user_id AS userId,
                   total_points AS totalPoints,
                   total_checkin_days AS totalCheckinDays,
                   total_qualified_days AS totalQualifiedDays,
                   current_streak AS currentStreak,
                   longest_streak AS longestStreak,
                   last_checkin_date AS lastCheckinDate
            FROM user_checkin_profile
            WHERE user_id = #{userId}
            """)
    ProfileRow findProfile(@Param("userId") long userId);

    @Select("""
            SELECT user_id AS userId,
                   total_points AS totalPoints,
                   total_checkin_days AS totalCheckinDays,
                   total_qualified_days AS totalQualifiedDays,
                   current_streak AS currentStreak,
                   longest_streak AS longestStreak,
                   last_checkin_date AS lastCheckinDate
            FROM user_checkin_profile
            WHERE user_id = #{userId}
            FOR UPDATE
            """)
    ProfileRow findProfileForUpdate(@Param("userId") long userId);

    @Insert("""
            INSERT INTO user_checkin_profile (
                user_id, total_points, total_checkin_days, total_qualified_days,
                current_streak, longest_streak, last_checkin_date, created_at, updated_at
            ) VALUES (
                #{userId}, 0, 0, 0, 0, 0, NULL, #{now}, #{now}
            )
            """)
    int insertProfile(@Param("userId") long userId, @Param("now") LocalDateTime now);

    @Update("""
            UPDATE user_checkin_profile
            SET total_points = #{totalPoints},
                total_checkin_days = #{totalCheckinDays},
                total_qualified_days = #{totalQualifiedDays},
                current_streak = #{currentStreak},
                longest_streak = #{longestStreak},
                last_checkin_date = #{lastCheckinDate},
                updated_at = #{now}
            WHERE user_id = #{userId}
            """)
    int updateProfile(
            @Param("userId") long userId,
            @Param("totalPoints") int totalPoints,
            @Param("totalCheckinDays") int totalCheckinDays,
            @Param("totalQualifiedDays") int totalQualifiedDays,
            @Param("currentStreak") int currentStreak,
            @Param("longestStreak") int longestStreak,
            @Param("lastCheckinDate") LocalDate lastCheckinDate,
            @Param("now") LocalDateTime now
    );

    @Insert("""
            INSERT INTO user_checkin_log (
                user_id, checkin_date, source, study_qualified, qualified_reason,
                points_earned, bonus_points, created_at, updated_at
            ) VALUES (
                #{userId}, #{checkinDate}, #{source}, #{studyQualified}, #{qualifiedReason},
                #{pointsEarned}, #{bonusPoints}, #{now}, #{now}
            )
            """)
    int insertLog(
            @Param("userId") long userId,
            @Param("checkinDate") LocalDate checkinDate,
            @Param("source") String source,
            @Param("studyQualified") boolean studyQualified,
            @Param("qualifiedReason") String qualifiedReason,
            @Param("pointsEarned") int pointsEarned,
            @Param("bonusPoints") int bonusPoints,
            @Param("now") LocalDateTime now
    );

    @Update("""
            UPDATE user_checkin_log
            SET study_qualified = TRUE,
                qualified_reason = #{reason},
                bonus_points = #{bonusPoints},
                updated_at = #{now}
            WHERE user_id = #{userId}
              AND checkin_date = #{checkinDate}
              AND study_qualified = FALSE
            """)
    int upgradeLogToQualified(
            @Param("userId") long userId,
            @Param("checkinDate") LocalDate checkinDate,
            @Param("reason") String reason,
            @Param("bonusPoints") int bonusPoints,
            @Param("now") LocalDateTime now
    );

    @Select("""
            SELECT checkin_date AS checkinDate,
                   source AS source,
                   study_qualified AS studyQualified,
                   qualified_reason AS qualifiedReason,
                   points_earned AS pointsEarned,
                   bonus_points AS bonusPoints
            FROM user_checkin_log
            WHERE user_id = #{userId}
              AND checkin_date >= #{startDate}
              AND checkin_date <= #{endDate}
            ORDER BY checkin_date ASC
            """)
    List<LogRow> findLogsBetween(
            @Param("userId") long userId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate
    );

    @Select("""
            SELECT badge_code AS badgeCode,
                   unlocked_at AS unlockedAt
            FROM user_checkin_badge
            WHERE user_id = #{userId}
            ORDER BY unlocked_at ASC, id ASC
            """)
    List<BadgeRow> findBadges(@Param("userId") long userId);

    @Insert("""
            INSERT INTO user_checkin_badge (user_id, badge_code, unlocked_at)
            VALUES (#{userId}, #{badgeCode}, #{unlockedAt})
            """)
    int insertBadge(
            @Param("userId") long userId,
            @Param("badgeCode") String badgeCode,
            @Param("unlockedAt") LocalDateTime unlockedAt
    );

    @Select("""
            SELECT COUNT(*)
            FROM quiz_attempt a
            JOIN quiz_question q ON q.id = a.question_id AND q.enabled = TRUE
            JOIN course c ON c.id = q.course_id AND c.enabled = TRUE
            WHERE a.user_id = #{userId}
              AND a.submitted_at >= #{todayStart}
              AND a.submitted_at < #{tomorrowStart}
            """)
    int countTodayQualifiedQuizAttempts(
            @Param("userId") long userId,
            @Param("todayStart") LocalDateTime todayStart,
            @Param("tomorrowStart") LocalDateTime tomorrowStart
    );

    record ProfileRow(
            Long userId,
            int totalPoints,
            int totalCheckinDays,
            int totalQualifiedDays,
            int currentStreak,
            int longestStreak,
            LocalDate lastCheckinDate
    ) {
    }

    record LogRow(
            LocalDate checkinDate,
            String source,
            boolean studyQualified,
            String qualifiedReason,
            int pointsEarned,
            int bonusPoints
    ) {
    }

    record BadgeRow(
            String badgeCode,
            LocalDateTime unlockedAt
    ) {
    }
}
