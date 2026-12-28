package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.LearningContextClient.HydratedHistoryEntry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 JDK 21 确定性长对话历史轮次混合召回器（BM25-IDF 词汇匹配 × 课程实体重合 × 时间衰减）。
 * 严格隔离在当前学生与当前会话内，仅召回已脱敏的早期轮次（跳过热窗口最近 4 条消息），
 * 并强制标注为“非权威课程证据”，防止历史错误回复固化为事实依据。
 */
public final class SessionHistoryRecallScorer {
    static final String RECALL_HEADER = "【相关历史对话召回（非权威课程证据，结论以图谱/教材为准）】";
    private static final double WEIGHT_LEXICAL = 0.55;
    private static final double WEIGHT_ENTITY = 0.30;
    private static final double WEIGHT_RECENCY = 0.15;
    private static final double RECENCY_LAMBDA = 0.18;
    private static final double BM25_K1 = 1.2;
    private static final double BM25_B = 0.75;
    private static final int MAX_QUESTION_CHARS = 100;
    private static final int MAX_ANSWER_CHARS = 160;

    private static final Pattern RECALL_CUE_PATTERN = Pattern.compile(
            "(刚才|刚刚|前面|之前|上次|上面|先前提|先前说|继续|再举|再解释|再说|回到|延续|结合上文|对照刚才|前文)"
    );
    private static final Pattern ASCII_TOKEN_PATTERN = Pattern.compile("[a-z0-9_+#.-]{2,}");
    private static final Pattern CJK_RUN_PATTERN = Pattern.compile("[\\p{IsHan}]{2,}");
    private static final Set<String> STOP_BIGRAMS = Set.of(
            "什么", "请问", "如何", "怎么", "可以", "一下", "我们", "你们", "这个", "那个",
            "因为", "所以", "如果", "就是", "还是", "或者", "为什么", "哪些", "怎样", "解释",
            "区别", "介绍", "帮我", "说明", "关于", "问题", "回答"
    );

    public record HistoryTurn(int turnIndex, String userText, String assistantText) {
        String combinedText() {
            String u = userText == null ? "" : userText;
            String a = assistantText == null ? "" : assistantText;
            return (u + "\n" + a).trim();
        }
    }

    private record ScoredTurn(HistoryTurn turn, double score) {
    }

    private SessionHistoryRecallScorer() {
    }

    public static boolean shouldRecallRemote(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        return RECALL_CUE_PATTERN.matcher(question).find();
    }

    /**
     * 将热窗口之前的历史消息按 USER + 紧随 ASSISTANT 切分为问答轮次。
     */
    public static List<HistoryTurn> groupOlderTurns(List<HydratedHistoryEntry> entries, int skipTailMessages) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        int end = Math.max(0, entries.size() - Math.max(0, skipTailMessages));
        if (end <= 0) {
            return List.of();
        }
        List<HistoryTurn> turns = new ArrayList<>();
        int turnIdx = 0;
        int i = 0;
        while (i < end) {
            HydratedHistoryEntry current = entries.get(i);
            if (current == null || current.content() == null || current.content().isBlank()) {
                i++;
                continue;
            }
            if ("USER".equalsIgnoreCase(current.role())) {
                String answer = "";
                if (i + 1 < end && entries.get(i + 1) != null
                        && "ASSISTANT".equalsIgnoreCase(entries.get(i + 1).role())) {
                    answer = safeClean(entries.get(i + 1).content());
                    i += 2;
                } else {
                    i += 1;
                }
                turns.add(new HistoryTurn(turnIdx++, safeClean(current.content()), answer));
            } else {
                turns.add(new HistoryTurn(turnIdx++, "", safeClean(current.content())));
                i += 1;
            }
        }
        return List.copyOf(turns);
    }

    /**
     * 基于 BM25-IDF 词汇重合、课程实体重合与时间衰减筛选最相关的早期历史轮次；
     * 词汇与实体均无命中的轮次绝不强行召回。
     */
    public static List<HistoryTurn> recallTopTurns(
            String question,
            List<String> focusEntities,
            List<HistoryTurn> olderTurns,
            int topK,
            double minScore
    ) {
        if (olderTurns == null || olderTurns.isEmpty() || topK <= 0) {
            return List.of();
        }
        Set<String> queryTerms = tokenize(question);
        Set<String> entities = normalizeEntities(focusEntities);
        if (queryTerms.isEmpty() && entities.isEmpty()) {
            return List.of();
        }

        int n = olderTurns.size();
        List<Map<String, Integer>> docTermFreqs = new ArrayList<>(n);
        int[] docLengths = new int[n];
        Map<String, Integer> docFreq = new HashMap<>();
        int totalLength = 0;

        for (int i = 0; i < n; i++) {
            List<String> tokens = tokenizeList(olderTurns.get(i).combinedText());
            Map<String, Integer> tf = new HashMap<>();
            for (String tok : tokens) {
                tf.merge(tok, 1, Integer::sum);
            }
            docTermFreqs.add(tf);
            docLengths[i] = tokens.size();
            totalLength += tokens.size();
            for (String term : tf.keySet()) {
                docFreq.merge(term, 1, Integer::sum);
            }
        }
        double avgDl = n == 0 || totalLength == 0 ? 1.0 : (double) totalLength / n;

        double[] rawBm25 = new double[n];
        double maxBm25 = 0.0;
        for (int i = 0; i < n; i++) {
            Map<String, Integer> tf = docTermFreqs.get(i);
            double dl = Math.max(1, docLengths[i]);
            double score = 0.0;
            for (String qTerm : queryTerms) {
                int freq = tf.getOrDefault(qTerm, 0);
                if (freq == 0) {
                    continue;
                }
                int df = docFreq.getOrDefault(qTerm, 0);
                double idf = Math.log(1.0 + (n - df + 0.5) / (df + 0.5));
                double denom = freq + BM25_K1 * (1.0 - BM25_B + BM25_B * (dl / avgDl));
                score += idf * ((freq * (BM25_K1 + 1.0)) / denom);
            }
            rawBm25[i] = score;
            if (score > maxBm25) {
                maxBm25 = score;
            }
        }

        int latestTurnIndex = olderTurns.get(n - 1).turnIndex();
        List<ScoredTurn> candidates = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            HistoryTurn turn = olderTurns.get(i);
            double lexicalNorm = maxBm25 > 0.0 ? Math.min(1.0, rawBm25[i] / maxBm25) : 0.0;
            double entityNorm = computeEntityMatch(turn.combinedText(), entities);
            // 严禁仅靠时间衰减把毫无关联的旧轮次强行塞入上下文
            if (rawBm25[i] <= 0.0 && entityNorm <= 0.0) {
                continue;
            }
            int age = Math.max(0, latestTurnIndex - turn.turnIndex());
            double recency = Math.exp(-RECENCY_LAMBDA * age);
            double combined = WEIGHT_LEXICAL * lexicalNorm + WEIGHT_ENTITY * entityNorm + WEIGHT_RECENCY * recency;
            if (combined >= minScore) {
                candidates.add(new ScoredTurn(turn, combined));
            }
        }

        candidates.sort(Comparator.comparingDouble(ScoredTurn::score).reversed()
                .thenComparing(Comparator.comparingInt((ScoredTurn st) -> st.turn().turnIndex()).reversed()));

        List<HistoryTurn> selected = new ArrayList<>();
        for (int i = 0; i < Math.min(topK, candidates.size()); i++) {
            selected.add(candidates.get(i).turn());
        }
        // 输出按时间正序重排，便于模型正确理解“先讲什么、后纠正什么”
        selected.sort(Comparator.comparingInt(HistoryTurn::turnIndex));
        return List.copyOf(selected);
    }

    public static String formatRecallBlock(List<HistoryTurn> recalled) {
        if (recalled == null || recalled.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(RECALL_HEADER).append('\n');
        for (HistoryTurn turn : recalled) {
            sb.append("- [第").append(turn.turnIndex() + 1).append("轮] ");
            if (turn.userText() != null && !turn.userText().isBlank()) {
                sb.append("问：").append(truncate(safeClean(turn.userText()), MAX_QUESTION_CHARS));
                if (turn.assistantText() != null && !turn.assistantText().isBlank()) {
                    sb.append(" | 答：").append(truncate(safeClean(turn.assistantText()), MAX_ANSWER_CHARS));
                }
            } else if (turn.assistantText() != null && !turn.assistantText().isBlank()) {
                sb.append("答：").append(truncate(safeClean(turn.assistantText()), MAX_ANSWER_CHARS));
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private static double computeEntityMatch(String docText, Set<String> entities) {
        if (entities.isEmpty() || docText == null || docText.isBlank()) {
            return 0.0;
        }
        String lower = docText.toLowerCase(Locale.ROOT);
        int hit = 0;
        for (String entity : entities) {
            if (lower.contains(entity)) {
                hit++;
            }
        }
        return (double) hit / entities.size();
    }

    private static Set<String> normalizeEntities(List<String> focusEntities) {
        if (focusEntities == null || focusEntities.isEmpty()) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String item : focusEntities) {
            if (item == null) {
                continue;
            }
            String clean = item.trim().toLowerCase(Locale.ROOT);
            if (clean.length() >= 2) {
                out.add(clean);
            }
        }
        return out;
    }

    static Set<String> tokenize(String text) {
        return new HashSet<>(tokenizeList(text));
    }

    private static List<String> tokenizeList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String lower = raw.toLowerCase(Locale.ROOT);
        List<String> tokens = new ArrayList<>();
        Matcher asciiMatcher = ASCII_TOKEN_PATTERN.matcher(lower);
        while (asciiMatcher.find()) {
            tokens.add(asciiMatcher.group());
        }
        Matcher cjkMatcher = CJK_RUN_PATTERN.matcher(lower);
        while (cjkMatcher.find()) {
            String run = cjkMatcher.group();
            for (int i = 0; i <= run.length() - 2; i++) {
                String bigram = run.substring(i, i + 2);
                if (!STOP_BIGRAMS.contains(bigram)) {
                    tokens.add(bigram);
                }
            }
        }
        return tokens;
    }

    private static String safeClean(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String neutralized = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(raw);
        String scrubbed = EvidenceAndAntiCheatMiddleware.scrubModelOutput(neutralized);
        return scrubbed.replaceAll("\\s+", " ").trim();
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxLen) + "...";
    }
}
