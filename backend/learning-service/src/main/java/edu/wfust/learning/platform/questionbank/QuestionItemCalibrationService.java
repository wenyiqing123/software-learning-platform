package edu.wfust.learning.platform.questionbank;

import edu.wfust.learning.platform.mapper.QuestionCalibrationMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于 EduCAT（IEEE TPAMI 2024）经典测量理论与 2PL-IRT 参数估计思路的题库实证标定服务：
 * - 计算每道题的经验通过率 p、去自项点二列区分度 r_pb、建议校准难度（1..5）与废题/过易/过难预警；
 * - 严格防护低样本（< 5 次作答）与零方差除零（绝不返回 NaN / Infinity）。
 */
@Service
public class QuestionItemCalibrationService {
    public static final int MIN_SAMPLE_SIZE = 5;
    private static final double DEFAULT_DISCRIMINATION = 1.15;

    private final QuestionCalibrationMapper mapper;

    public QuestionItemCalibrationService(QuestionCalibrationMapper mapper) {
        this.mapper = mapper;
    }

    public List<CalibrationItem> calibrate(Long courseId) {
        List<QuestionCalibrationMapper.QuestionRow> questions = mapper.findQuestions(courseId);
        if (questions == null || questions.isEmpty()) {
            return List.of();
        }
        List<QuestionCalibrationMapper.AttemptRow> attempts = mapper.findRecentAttempts(courseId);
        if (attempts == null) {
            attempts = List.of();
        }

        // 先统计每个学生的累计答题数与答对数（用于留一法点二列相关）
        Map<Long, int[]> userTotals = new HashMap<>();
        Map<Long, List<QuestionCalibrationMapper.AttemptRow>> byQuestion = new HashMap<>();
        for (var row : attempts) {
            if (row == null || row.questionId() == null || row.userId() == null) {
                continue;
            }
            int ok = Boolean.TRUE.equals(row.correct()) ? 1 : 0;
            userTotals.computeIfAbsent(row.userId(), k -> new int[2]);
            userTotals.get(row.userId())[0] += ok;
            userTotals.get(row.userId())[1] += 1;
            byQuestion.computeIfAbsent(row.questionId(), k -> new ArrayList<>()).add(row);
        }

        List<CalibrationItem> results = new ArrayList<>(questions.size());
        for (var q : questions) {
            int currentDiff = clampDifficulty(q.difficulty());
            List<QuestionCalibrationMapper.AttemptRow> qAttempts = byQuestion.getOrDefault(q.questionId(), List.of());
            results.add(evaluateQuestion(q, currentDiff, qAttempts, userTotals));
        }
        return results;
    }

    public Map<Long, ItemParams> loadCalibrationMap(Long courseId) {
        Map<Long, ItemParams> map = new HashMap<>();
        for (CalibrationItem item : calibrate(courseId)) {
            if (item.sampleSize() >= MIN_SAMPLE_SIZE) {
                map.put(item.questionId(), new ItemParams(
                        item.sampleSize(),
                        item.calibratedDifficulty(),
                        item.estimatedDiscrimination(),
                        item.pointBiserial()
                ));
            }
        }
        return map;
    }

    @Transactional
    public CalibrationItem applyCalibratedDifficulty(long questionId) {
        List<CalibrationItem> all = calibrate(null);
        CalibrationItem target = all.stream()
                .filter(item -> item.questionId() != null && item.questionId() == questionId)
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "题目不存在或已停用"));
        if (target.sampleSize() < MIN_SAMPLE_SIZE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "作答样本不足 5 条，暂不支持自动校准难度");
        }
        mapper.updateDifficulty(questionId, target.calibratedDifficulty());
        String refreshedStatus = classifyStatus(
                target.sampleSize(), target.empiricalPassRate(), target.pointBiserial(),
                target.calibratedDifficulty(), target.calibratedDifficulty());
        return new CalibrationItem(
                target.questionId(),
                target.courseId(),
                target.stem(),
                target.knowledgePointName(),
                target.calibratedDifficulty(),
                target.calibratedDifficulty(),
                target.sampleSize(),
                target.empiricalPassRate(),
                target.pointBiserial(),
                target.estimatedDiscrimination(),
                refreshedStatus,
                statusLabel(refreshedStatus)
        );
    }

    private CalibrationItem evaluateQuestion(
            QuestionCalibrationMapper.QuestionRow q,
            int currentDiff,
            List<QuestionCalibrationMapper.AttemptRow> qAttempts,
            Map<Long, int[]> userTotals
    ) {
        int n = qAttempts.size();
        if (n == 0) {
            return new CalibrationItem(
                    q.questionId(), q.courseId(), q.stem(), q.knowledgePointName(),
                    currentDiff, currentDiff, 0, 0.0, 0.0, DEFAULT_DISCRIMINATION,
                    "LOW_SAMPLE", statusLabel("LOW_SAMPLE")
            );
        }
        int correctCount = 0;
        for (var a : qAttempts) {
            if (Boolean.TRUE.equals(a.correct())) {
                correctCount++;
            }
        }
        double passRate = round4((double) correctCount / n);
        int suggestedDiff = n < MIN_SAMPLE_SIZE ? currentDiff : mapDifficulty(passRate);
        double rpb = n < MIN_SAMPLE_SIZE ? 0.0 : computePointBiserial(qAttempts, userTotals);
        double discrimination = n < MIN_SAMPLE_SIZE
                ? DEFAULT_DISCRIMINATION
                : round2(clamp(0.75 + 1.4 * Math.max(0.0, rpb), 0.55, 1.95));
        String status = classifyStatus(n, passRate, rpb, currentDiff, suggestedDiff);
        return new CalibrationItem(
                q.questionId(),
                q.courseId(),
                q.stem(),
                q.knowledgePointName(),
                currentDiff,
                suggestedDiff,
                n,
                passRate,
                rpb,
                discrimination,
                status,
                statusLabel(status)
        );
    }

    private static double computePointBiserial(
            List<QuestionCalibrationMapper.AttemptRow> qAttempts,
            Map<Long, int[]> userTotals
    ) {
        List<double[]> pairs = new ArrayList<>(qAttempts.size());
        double sumAll = 0.0;
        double sum1 = 0.0;
        double sum0 = 0.0;
        int n1 = 0;
        int n0 = 0;
        for (var a : qAttempts) {
            int ok = Boolean.TRUE.equals(a.correct()) ? 1 : 0;
            int[] total = userTotals.get(a.userId());
            if (total == null || total[1] <= 1) {
                continue;
            }
            double otherRate = (double) (total[0] - ok) / (total[1] - 1);
            pairs.add(new double[]{ok, otherRate});
            sumAll += otherRate;
            if (ok == 1) {
                sum1 += otherRate;
                n1++;
            } else {
                sum0 += otherRate;
                n0++;
            }
        }
        int totalPairs = n1 + n0;
        if (totalPairs < MIN_SAMPLE_SIZE || n1 == 0 || n0 == 0) {
            return 0.0;
        }
        double meanAll = sumAll / totalPairs;
        double varSum = 0.0;
        for (double[] p : pairs) {
            double diff = p[1] - meanAll;
            varSum += diff * diff;
        }
        double sd = Math.sqrt(varSum / totalPairs);
        if (!Double.isFinite(sd) || sd < 1e-6) {
            return 0.0;
        }
        double mean1 = sum1 / n1;
        double mean0 = sum0 / n0;
        double prop1 = (double) n1 / totalPairs;
        double prop0 = (double) n0 / totalPairs;
        double rpb = ((mean1 - mean0) / sd) * Math.sqrt(prop1 * prop0);
        if (!Double.isFinite(rpb)) {
            return 0.0;
        }
        return round4(clamp(rpb, -1.0, 1.0));
    }

    static int mapDifficulty(double passRate) {
        if (passRate >= 0.85) return 1;
        if (passRate >= 0.70) return 2;
        if (passRate >= 0.45) return 3;
        if (passRate >= 0.25) return 4;
        return 5;
    }

    private static String classifyStatus(
            int sampleSize,
            double passRate,
            double rpb,
            int currentDiff,
            int suggestedDiff
    ) {
        if (sampleSize < MIN_SAMPLE_SIZE) return "LOW_SAMPLE";
        if (rpb < 0.05) return "REVIEW_REQUIRED";
        if (passRate >= 0.92) return "TOO_EASY";
        if (passRate <= 0.15) return "TOO_HARD";
        if (suggestedDiff != currentDiff) return "DRIFTED";
        return "HEALTHY";
    }

    private static String statusLabel(String status) {
        return switch (status) {
            case "LOW_SAMPLE" -> "样本不足";
            case "REVIEW_REQUIRED" -> "废题/区分度预警";
            case "TOO_EASY" -> "题目过易";
            case "TOO_HARD" -> "题目过难";
            case "DRIFTED" -> "建议校准难度";
            default -> "测量学健康";
        };
    }

    private static int clampDifficulty(Integer raw) {
        if (raw == null) return 3;
        return Math.max(1, Math.min(5, raw));
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }

    private static double round4(double val) {
        return Math.round(val * 10000.0) / 10000.0;
    }

    public record ItemParams(int sampleSize, int calibratedDifficulty, double estimatedDiscrimination, double pointBiserial) { }

    public record CalibrationItem(
            Long questionId,
            Long courseId,
            String stem,
            String knowledgePointName,
            int currentDifficulty,
            int calibratedDifficulty,
            int sampleSize,
            double empiricalPassRate,
            double pointBiserial,
            double estimatedDiscrimination,
            String status,
            String statusLabel
    ) { }
}
