package edu.wfust.learning.platform.checkin;

import java.util.List;

/**
 * 签到里程碑徽章静态目录，定义解锁阈值与进度计算口径。
 */
public final class CheckinBadgeCatalog {
    public enum Metric {
        TOTAL_CHECKIN_DAYS,
        LONGEST_STREAK,
        TOTAL_QUALIFIED_DAYS,
        TOTAL_POINTS
    }

    public record BadgeDefinition(
            String code,
            String name,
            String description,
            Metric metric,
            int target
    ) {
        public int progressOf(int totalCheckinDays, int longestStreak, int totalQualifiedDays, int totalPoints) {
            int raw = switch (metric) {
                case TOTAL_CHECKIN_DAYS -> totalCheckinDays;
                case LONGEST_STREAK -> longestStreak;
                case TOTAL_QUALIFIED_DAYS -> totalQualifiedDays;
                case TOTAL_POINTS -> totalPoints;
            };
            return Math.min(Math.max(raw, 0), target);
        }

        public boolean satisfied(int totalCheckinDays, int longestStreak, int totalQualifiedDays, int totalPoints) {
            int raw = switch (metric) {
                case TOTAL_CHECKIN_DAYS -> totalCheckinDays;
                case LONGEST_STREAK -> longestStreak;
                case TOTAL_QUALIFIED_DAYS -> totalQualifiedDays;
                case TOTAL_POINTS -> totalPoints;
            };
            return raw >= target;
        }
    }

    private static final List<BadgeDefinition> DEFINITIONS = List.of(
            new BadgeDefinition("FIRST_CHECKIN", "初启知序", "完成首次每日签到", Metric.TOTAL_CHECKIN_DAYS, 1),
            new BadgeDefinition("STREAK_3", "三日成习", "最长连续签到达到 3 天", Metric.LONGEST_STREAK, 3),
            new BadgeDefinition("STREAK_7", "七日坚守", "最长连续签到达到 7 天", Metric.LONGEST_STREAK, 7),
            new BadgeDefinition("STREAK_21", "廿一养成", "最长连续签到达到 21 天", Metric.LONGEST_STREAK, 21),
            new BadgeDefinition("GOLDEN_5", "星光求知", "累计金星学习日达到 5 天", Metric.TOTAL_QUALIFIED_DAYS, 5),
            new BadgeDefinition("POINTS_100", "百学积微", "累计签到积分达到 100 分", Metric.TOTAL_POINTS, 100)
    );

    private CheckinBadgeCatalog() {
    }

    public static List<BadgeDefinition> all() {
        return DEFINITIONS;
    }
}
