package edu.wfust.learning.platform.checkin;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 每日双轨签到与学习徽章对外响应模型。
 */
public final class CheckinModels {
    private CheckinModels() {
    }

    public record CheckinDayItem(
            String date,
            String source,
            boolean studyQualified,
            String qualifiedReason,
            int pointsEarned
    ) {
    }

    public record CheckinWeekDayItem(
            String date,
            String label,
            boolean checkedIn,
            boolean studyQualified,
            boolean isToday
    ) {
    }

    public record CheckinBadgeItem(
            String code,
            String name,
            String description,
            boolean unlocked,
            LocalDateTime unlockedAt,
            int progressCurrent,
            int progressTarget
    ) {
    }

    public record CheckinNextBadge(
            String code,
            String name,
            int progressCurrent,
            int progressTarget
    ) {
    }

    public record CheckinSummaryResponse(
            String today,
            String month,
            boolean checkedInToday,
            boolean qualifiedToday,
            String qualifiedReason,
            int todayPointsEarned,
            int totalPoints,
            int totalCheckinDays,
            int totalQualifiedDays,
            int currentStreak,
            int longestStreak,
            boolean streakAtRisk,
            String dailyTip,
            List<CheckinDayItem> days,
            List<CheckinWeekDayItem> weekDays,
            List<CheckinBadgeItem> badges,
            CheckinNextBadge nextBadge
    ) {
    }

    public record CheckinActionResponse(
            boolean alreadyCheckedIn,
            int pointsAwarded,
            List<CheckinBadgeItem> newlyUnlockedBadges,
            CheckinSummaryResponse summary
    ) {
    }
}
