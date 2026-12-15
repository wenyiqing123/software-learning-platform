package edu.wfust.learning.ai.agent.workspace;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 轻量确定性 Unified Diff 生成器，用于展示会话工作区学习产物的行级修订对比。
 */
public final class WorkspaceDiffGenerator {
    private static final int MAX_DIFF_CHARS = 4000;

    private WorkspaceDiffGenerator() {
    }

    public record DiffResult(String unifiedDiff, int addedLines, int removedLines) {
    }

    private enum OpKind {
        EQUAL,
        DELETE,
        INSERT
    }

    private record DiffOp(OpKind kind, int oldLineNo, int newLineNo, String line) {
    }

    public static DiffResult generateUnifiedDiff(String previousContent, String nextContent, int contextLines) {
        String prev = previousContent == null ? "" : previousContent;
        String next = nextContent == null ? "" : nextContent;
        if (prev.equals(next)) {
            return new DiffResult("", 0, 0);
        }

        List<String> oldLines = splitLines(prev);
        List<String> newLines = splitLines(next);
        int ctx = Math.max(0, Math.min(5, contextLines));

        // 极大行数退化保护，避免 LCS DP 矩阵过高内存消耗
        if ((long) oldLines.size() * newLines.size() > 250_000L) {
            return fallbackFullDiff(oldLines, newLines);
        }

        List<DiffOp> ops = computeLcsOps(oldLines, newLines);
        int added = 0;
        int removed = 0;
        for (DiffOp op : ops) {
            if (op.kind() == OpKind.INSERT) {
                added++;
            } else if (op.kind() == OpKind.DELETE) {
                removed++;
            }
        }
        String unified = formatHunks(ops, ctx);
        return new DiffResult(truncateDiff(unified), added, removed);
    }

    private static List<String> splitLines(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        return Arrays.asList(text.split("\\r?\\n", -1));
    }

    private static List<DiffOp> computeLcsOps(List<String> oldLines, List<String> newLines) {
        int m = oldLines.size();
        int n = newLines.size();
        int[][] dp = new int[m + 1][n + 1];
        for (int i = m - 1; i >= 0; i--) {
            String left = oldLines.get(i);
            for (int j = n - 1; j >= 0; j--) {
                if (left.equals(newLines.get(j))) {
                    dp[i][j] = dp[i + 1][j + 1] + 1;
                } else {
                    dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
                }
            }
        }

        List<DiffOp> ops = new ArrayList<>(m + n);
        int i = 0;
        int j = 0;
        while (i < m && j < n) {
            if (oldLines.get(i).equals(newLines.get(j))) {
                ops.add(new DiffOp(OpKind.EQUAL, i + 1, j + 1, oldLines.get(i)));
                i++;
                j++;
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                ops.add(new DiffOp(OpKind.DELETE, i + 1, j + 1, oldLines.get(i)));
                i++;
            } else {
                ops.add(new DiffOp(OpKind.INSERT, i + 1, j + 1, newLines.get(j)));
                j++;
            }
        }
        while (i < m) {
            ops.add(new DiffOp(OpKind.DELETE, i + 1, j + 1, oldLines.get(i)));
            i++;
        }
        while (j < n) {
            ops.add(new DiffOp(OpKind.INSERT, i + 1, j + 1, newLines.get(j)));
            j++;
        }
        return ops;
    }

    private static String formatHunks(List<DiffOp> ops, int ctx) {
        List<int[]> changeSpans = new ArrayList<>();
        int idx = 0;
        while (idx < ops.size()) {
            if (ops.get(idx).kind() == OpKind.EQUAL) {
                idx++;
                continue;
            }
            int start = Math.max(0, idx - ctx);
            int end = idx;
            while (end < ops.size()) {
                if (ops.get(end).kind() != OpKind.EQUAL) {
                    end++;
                    continue;
                }
                int eqRun = 0;
                while (end + eqRun < ops.size() && ops.get(end + eqRun).kind() == OpKind.EQUAL) {
                    eqRun++;
                }
                if (end + eqRun < ops.size() && eqRun <= ctx * 2) {
                    end += eqRun;
                } else {
                    break;
                }
            }
            int hunkEnd = Math.min(ops.size() - 1, end - 1 + ctx);
            changeSpans.add(new int[]{start, hunkEnd});
            idx = hunkEnd + 1;
        }

        if (changeSpans.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("--- previous\n+++ current\n");
        for (int[] span : changeSpans) {
            int s = span[0];
            int e = span[1];
            int oldStart = ops.get(s).oldLineNo();
            int newStart = ops.get(s).newLineNo();
            int oldCount = 0;
            int newCount = 0;
            for (int k = s; k <= e; k++) {
                OpKind kind = ops.get(k).kind();
                if (kind == OpKind.EQUAL || kind == OpKind.DELETE) {
                    oldCount++;
                }
                if (kind == OpKind.EQUAL || kind == OpKind.INSERT) {
                    newCount++;
                }
            }
            if (oldCount == 0) {
                oldStart = Math.max(0, oldStart - 1);
            }
            sb.append("@@ -").append(oldStart).append(',').append(oldCount)
                    .append(" +").append(newStart).append(',').append(newCount).append(" @@\n");
            for (int k = s; k <= e; k++) {
                DiffOp op = ops.get(k);
                char prefix = switch (op.kind()) {
                    case EQUAL -> ' ';
                    case DELETE -> '-';
                    case INSERT -> '+';
                };
                sb.append(prefix).append(' ').append(op.line()).append('\n');
            }
        }
        return sb.toString().stripTrailing();
    }

    private static DiffResult fallbackFullDiff(List<String> oldLines, List<String> newLines) {
        StringBuilder sb = new StringBuilder("--- previous\n+++ current\n");
        sb.append("@@ -1,").append(oldLines.size()).append(" +1,").append(newLines.size()).append(" @@\n");
        for (String line : oldLines) {
            sb.append("- ").append(line).append('\n');
            if (sb.length() >= MAX_DIFF_CHARS) {
                break;
            }
        }
        for (String line : newLines) {
            sb.append("+ ").append(line).append('\n');
            if (sb.length() >= MAX_DIFF_CHARS) {
                break;
            }
        }
        return new DiffResult(truncateDiff(sb.toString().stripTrailing()), newLines.size(), oldLines.size());
    }

    private static String truncateDiff(String raw) {
        if (raw == null || raw.length() <= MAX_DIFF_CHARS) {
            return raw == null ? "" : raw;
        }
        return raw.substring(0, MAX_DIFF_CHARS) + "\n...（差异较长，已截断展示）";
    }
}
