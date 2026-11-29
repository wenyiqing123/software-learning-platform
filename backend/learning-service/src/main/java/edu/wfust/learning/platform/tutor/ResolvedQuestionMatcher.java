package edu.wfust.learning.platform.tutor;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 零图谱证据场景下的提问前置过滤器与教师既往已解答知识匹配器。
 * 采用确定性短语切分与双字窗口相似度，避免把寒暄/无效短句推送给教师队列，
 * 并在严格满足阈值时复用历史权威教师解答（不泄露原提问学生身份）。
 */
final class ResolvedQuestionMatcher {
    private static final int MIN_EFFECTIVE_CHARS = 4;
    private static final double MIN_BIGRAM_JACCARD = 0.60;
    private static final double MIN_PHRASE_JACCARD = 0.65;

    private static final Pattern STRIP_PUNCT_AND_SPACE = Pattern.compile("[\\p{P}\\p{S}\\s]+");
    private static final Pattern WORD_CHAR = Pattern.compile("[\\u4e00-\\u9fa5a-zA-Z]");
    private static final Pattern TRAILING_PARTICLES = Pattern.compile("[吗呢啊呀啦吧哦嘛]+$");
    private static final Pattern ASCII_TOKEN = Pattern.compile("[a-z0-9]{2,}");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4e00-\\u9fa5]{2,}");

    private static final Pattern FILLER_SPLIT_PATTERN = Pattern.compile(
            "(?:请问|老师|我想问一下|想问一下|问一下|帮我解释|解释一下|介绍一下|什么是|什么叫|" +
                    "为什么|怎么样|怎么理解|怎么|怎样|如何|有哪些|有什么|区别在哪里|有何区别|什么区别|" +
                    "的区别|区别|能举例说明|一下|以及|还是|[\\p{P}\\p{S}\\s和与跟及或的在中小])+"
    );

    private static final Set<String> CHITCHAT_PHRASES = Set.of(
            "你好", "您好", "你好呀", "在吗", "有人吗", "在不在",
            "hi", "hello", "hey", "thanks", "thankyou", "thx",
            "谢谢", "谢谢老师", "多谢", "感谢", "好的", "好吧", "行",
            "ok", "okay", "明白了", "知道了", "了解", "收到", "再见", "拜拜",
            "测试", "test", "哈哈", "呵呵", "嗯嗯", "哦哦", "嗯", "哦",
            "你是谁", "你能干什么", "介绍一下你自己"
    );

    private ResolvedQuestionMatcher() { }

    record ResolvedCandidate(
            long id,
            String questionText,
            String teacherReply,
            String teacherName,
            String knowledgePointHint,
            LocalDateTime repliedAt
    ) { }

    record MatchResult(ResolvedCandidate candidate, double score) { }

    static boolean isNonQuestionOrChitchat(String questionText) {
        if (questionText == null || questionText.isBlank()) {
            return true;
        }
        String compact = STRIP_PUNCT_AND_SPACE.matcher(questionText).replaceAll("").toLowerCase(Locale.ROOT);
        if (compact.isEmpty() || !WORD_CHAR.matcher(compact).find()) {
            return true;
        }
        String withoutParticle = TRAILING_PARTICLES.matcher(compact).replaceAll("");
        if (CHITCHAT_PHRASES.contains(compact) || CHITCHAT_PHRASES.contains(withoutParticle)) {
            return true;
        }
        return withoutParticle.length() < MIN_EFFECTIVE_CHARS;
    }

    static Optional<MatchResult> findBestMatch(String queryText, List<ResolvedCandidate> candidates) {
        if (queryText == null || queryText.isBlank() || candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }
        QuestionSignature querySig = extractSignature(queryText);
        if (querySig.normalizedWhole().isEmpty()) {
            return Optional.empty();
        }

        MatchResult best = null;
        for (ResolvedCandidate candidate : candidates) {
            if (candidate == null || candidate.questionText() == null || candidate.teacherReply() == null
                    || candidate.teacherReply().isBlank()) {
                continue;
            }
            QuestionSignature candSig = extractSignature(candidate.questionText());
            if (candSig.normalizedWhole().isEmpty()) {
                continue;
            }
            if (querySig.normalizedWhole().equals(candSig.normalizedWhole())) {
                return Optional.of(new MatchResult(candidate, 1.0));
            }
            int sharedBigrams = intersectionSize(querySig.bigrams(), candSig.bigrams());
            if (sharedBigrams < 2) {
                continue;
            }
            double bigramJaccard = jaccard(querySig.bigrams(), candSig.bigrams());
            double phraseJaccard = jaccard(querySig.phrases(), candSig.phrases());
            boolean matched = bigramJaccard >= MIN_BIGRAM_JACCARD
                    || (phraseJaccard >= MIN_PHRASE_JACCARD && sharedBigrams >= 3);
            if (!matched) {
                continue;
            }
            double score = Math.max(bigramJaccard, phraseJaccard);
            if (best == null || score > best.score()) {
                best = new MatchResult(candidate, score);
            }
        }
        return Optional.ofNullable(best);
    }

    private static QuestionSignature extractSignature(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT);
        String whole = STRIP_PUNCT_AND_SPACE.matcher(lower).replaceAll("");
        String[] parts = FILLER_SPLIT_PATTERN.split(lower);
        Set<String> phrases = new LinkedHashSet<>();
        Set<String> bigrams = new LinkedHashSet<>();
        for (String part : parts) {
            String trimmed = TRAILING_PARTICLES.matcher(part.strip()).replaceAll("");
            if (trimmed.length() < 2) {
                continue;
            }
            phrases.add(trimmed);
            Matcher cjk = CJK_RUN.matcher(trimmed);
            while (cjk.find()) {
                String run = cjk.group();
                for (int i = 0; i <= run.length() - 2; i++) {
                    bigrams.add(run.substring(i, i + 2));
                }
            }
            Matcher ascii = ASCII_TOKEN.matcher(trimmed);
            while (ascii.find()) {
                bigrams.add(ascii.group());
            }
        }
        return new QuestionSignature(whole, Set.copyOf(phrases), Set.copyOf(bigrams));
    }

    private static int intersectionSize(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        int count = 0;
        for (String item : a) {
            if (b.contains(item)) count++;
        }
        return count;
    }

    private static double jaccard(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        int inter = intersectionSize(a, b);
        if (inter == 0) return 0.0;
        int union = a.size() + b.size() - inter;
        return union <= 0 ? 0.0 : (double) inter / union;
    }

    private record QuestionSignature(String normalizedWhole, Set<String> phrases, Set<String> bigrams) { }
}
