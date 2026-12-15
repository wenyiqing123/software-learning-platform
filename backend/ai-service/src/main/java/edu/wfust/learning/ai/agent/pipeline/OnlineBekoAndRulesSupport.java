package edu.wfust.learning.ai.agent.pipeline;

import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.SlidePayload;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 在线轻量 {@code BEKO EKG} 原文逐字重定位与 {@code rules_only} 确定性结构守卫（零额外大模型调用）：
 * 1. 基于当前幻灯片原文，按“同时逐字包含主语与宾语的最短连续原句”重定位并核实 evidenceQuote；
 * 2. 移植离线 verification_guards 与 relation_constraints 的确定性结构检查（反自环、长从句主语、非对称逆边与极性互斥），
 *    仅标记规则告警并将默认勾选降级为未勾选交由教师审校，绝不静默篡改三元组内容。
 */
final class OnlineBekoAndRulesSupport {
    static final String EVIDENCE_VERBATIM_MATCHED = "VERBATIM_MATCHED";
    static final String EVIDENCE_MODEL_SUMMARY = "MODEL_SUMMARY";
    static final String EVIDENCE_NONE = "NONE";

    static final String FLAG_IRREFLEXIVE_SELF_LOOP = "POSSIBLE_IRREFLEXIVE_SELF_LOOP";
    static final String FLAG_CLAUSAL_SUBJECT = "POSSIBLE_CLAUSAL_SUBJECT";
    static final String FLAG_ASYMMETRIC_CONFLICT = "ASYMMETRIC_RELATION_CONFLICT";
    static final String FLAG_OPPOSITE_CONFLICT = "OPPOSITE_RELATION_CONFLICT";

    private static final int CLAUSAL_SUBJECT_MIN_CHARS = 18;
    private static final Pattern SENTENCE_SPLIT_PATTERN = Pattern.compile("[。！？；\\r\\n]+");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");

    private static final Set<String> IRREFLEXIVE_RELATIONS = Set.of(
            "包含", "步骤", "任务", "评估标准", "前置于", "组成", "分为", "对比"
    );
    private static final Set<String> ASYMMETRIC_RELATIONS = Set.of("前置于");
    private static final List<List<String>> OPPOSITE_RELATION_PAIRS = List.of(
            List.of("反映", "不反映"),
            List.of("包含", "不包含"),
            List.of("属于", "不属于"),
            List.of("支持", "不支持")
    );

    record EvidenceRelocation(
            String evidenceQuote,
            List<Integer> slideNumbers,
            String evidenceStatus
    ) { }

    record GuardCandidate(
            String key,
            String subject,
            String predicate,
            String object
    ) { }

    private OnlineBekoAndRulesSupport() {
    }

    static EvidenceRelocation relocateEvidence(
            String subject,
            String object,
            List<Integer> slideNumbers,
            List<Integer> chunkSlides,
            String modelQuote,
            Map<Integer, SlidePayload> slideByNo
    ) {
        String cleanModelQuote = PptJsonSupport.truncate(
                EvidenceAndAntiCheatMiddleware.scrubModelOutput(modelQuote == null ? "" : modelQuote).trim(),
                320
        );
        if (subject == null || subject.isBlank() || object == null || object.isBlank()
                || slideByNo == null || slideByNo.isEmpty()) {
            return new EvidenceRelocation(
                    cleanModelQuote,
                    slideNumbers == null ? List.of() : List.copyOf(slideNumbers),
                    cleanModelQuote.isBlank() ? EVIDENCE_NONE : EVIDENCE_MODEL_SUMMARY
            );
        }

        String normSubj = normalizeForMatch(subject);
        String normObj = normalizeForMatch(object);
        if (normSubj.isBlank() || normObj.isBlank()) {
            return new EvidenceRelocation(
                    cleanModelQuote,
                    slideNumbers == null ? List.of() : List.copyOf(slideNumbers),
                    cleanModelQuote.isBlank() ? EVIDENCE_NONE : EVIDENCE_MODEL_SUMMARY
            );
        }

        List<Integer> searchOrder = buildSearchOrder(slideNumbers, chunkSlides, slideByNo);
        String bestSentence = null;
        int bestSlideNo = -1;

        for (Integer slideNo : searchOrder) {
            SlidePayload slide = slideByNo.get(slideNo);
            if (slide == null) {
                continue;
            }
            for (String sentence : extractSentences(slide)) {
                String normSentence = normalizeForMatch(sentence);
                if (normSentence.contains(normSubj) && normSentence.contains(normObj)) {
                    if (bestSentence == null || sentence.length() < bestSentence.length()) {
                        bestSentence = sentence;
                        bestSlideNo = slideNo;
                    }
                }
            }
            if (bestSentence != null) {
                break;
            }
        }

        if (bestSentence != null) {
            List<Integer> resolvedSlides = mergeVerifiedSlide(slideNumbers, bestSlideNo);
            String safeVerbatim = PptJsonSupport.truncate(
                    EvidenceAndAntiCheatMiddleware.scrubModelOutput(bestSentence).trim(),
                    320
            );
            if (!safeVerbatim.isBlank()) {
                return new EvidenceRelocation(safeVerbatim, resolvedSlides, EVIDENCE_VERBATIM_MATCHED);
            }
        }

        return new EvidenceRelocation(
                cleanModelQuote,
                slideNumbers == null ? List.of() : List.copyOf(slideNumbers),
                cleanModelQuote.isBlank() ? EVIDENCE_NONE : EVIDENCE_MODEL_SUMMARY
        );
    }

    static Map<String, List<String>> detectRuleFlags(List<GuardCandidate> items) {
        Map<String, Set<String>> flagsByKey = new LinkedHashMap<>();
        if (items == null || items.isEmpty()) {
            return Map.of();
        }

        // 1. 单条静态结构规则：反自环与长从句畸形主语（对齐 verification_guards.py）
        Set<String> asymmetricKeys = new LinkedHashSet<>();
        Map<String, List<GuardCandidate>> byEntityPair = new LinkedHashMap<>();

        for (GuardCandidate item : items) {
            if (item == null || item.key() == null || item.key().isBlank()) {
                continue;
            }
            String subj = item.subject() == null ? "" : item.subject().trim();
            String pred = item.predicate() == null ? "" : item.predicate().trim();
            String obj = item.object() == null ? "" : item.object().trim();

            Set<String> flags = flagsByKey.computeIfAbsent(item.key(), k -> new LinkedHashSet<>());
            String normSubj = normalizeKeyToken(subj);
            String normObj = normalizeKeyToken(obj);
            if (!normSubj.isBlank() && normSubj.equals(normObj) && IRREFLEXIVE_RELATIONS.contains(pred)) {
                flags.add(FLAG_IRREFLEXIVE_SELF_LOOP);
            }
            if (isClausalSubject(subj)) {
                flags.add(FLAG_CLAUSAL_SUBJECT);
            }
            if (ASYMMETRIC_RELATIONS.contains(pred) && !normSubj.equals(normObj)) {
                asymmetricKeys.add(normSubj + "|" + pred + "|" + normObj);
            }
            String pairKey = normSubj + "|" + normObj;
            byEntityPair.computeIfAbsent(pairKey, k -> new ArrayList<>()).add(item);
        }

        // 2. 批内非对称关系逆边冲突（如 A 前置于 B 与 B 前置于 A 同时出现）
        for (GuardCandidate item : items) {
            if (item == null || item.key() == null) {
                continue;
            }
            String pred = item.predicate() == null ? "" : item.predicate().trim();
            if (!ASYMMETRIC_RELATIONS.contains(pred)) {
                continue;
            }
            String normSubj = normalizeKeyToken(item.subject());
            String normObj = normalizeKeyToken(item.object());
            if (!normSubj.equals(normObj) && asymmetricKeys.contains(normObj + "|" + pred + "|" + normSubj)) {
                flagsByKey.computeIfAbsent(item.key(), k -> new LinkedHashSet<>()).add(FLAG_ASYMMETRIC_CONFLICT);
            }
        }

        // 3. 批内同主宾极性互斥冲突（如 反映 vs 不反映）
        for (List<GuardCandidate> pairItems : byEntityPair.values()) {
            if (pairItems.size() < 2) {
                continue;
            }
            Set<String> predicates = new LinkedHashSet<>();
            for (GuardCandidate candidate : pairItems) {
                if (candidate.predicate() != null && !candidate.predicate().isBlank()) {
                    predicates.add(candidate.predicate().trim());
                }
            }
            for (List<String> pair : OPPOSITE_RELATION_PAIRS) {
                String positive = pair.get(0);
                String negative = pair.get(1);
                if (predicates.contains(positive) && predicates.contains(negative)) {
                    for (GuardCandidate candidate : pairItems) {
                        String pred = candidate.predicate() == null ? "" : candidate.predicate().trim();
                        if (positive.equals(pred) || negative.equals(pred)) {
                            flagsByKey.computeIfAbsent(candidate.key(), k -> new LinkedHashSet<>())
                                    .add(FLAG_OPPOSITE_CONFLICT);
                        }
                    }
                }
            }
        }

        Map<String, List<String>> immutable = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> entry : flagsByKey.entrySet()) {
            immutable.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return immutable;
    }

    private static boolean isClausalSubject(String subject) {
        if (subject == null || subject.length() < CLAUSAL_SUBJECT_MIN_CHARS) {
            return false;
        }
        boolean hasMarker = countOccurrences(subject, "是否") >= 2
                || subject.contains("以至于")
                || subject.contains("得以实现")
                || subject.contains("是指");
        return hasMarker;
    }

    private static int countOccurrences(String text, String sub) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(sub, idx)) >= 0) {
            count++;
            idx += sub.length();
        }
        return count;
    }

    private static List<Integer> buildSearchOrder(
            List<Integer> slideNumbers,
            List<Integer> chunkSlides,
            Map<Integer, SlidePayload> slideByNo
    ) {
        Set<Integer> ordered = new LinkedHashSet<>();
        if (slideNumbers != null) {
            for (Integer s : slideNumbers) {
                if (s != null && slideByNo.containsKey(s)) {
                    ordered.add(s);
                }
            }
        }
        if (chunkSlides != null) {
            for (Integer s : chunkSlides) {
                if (s != null && slideByNo.containsKey(s)) {
                    ordered.add(s);
                }
            }
        }
        if (ordered.isEmpty()) {
            ordered.addAll(slideByNo.keySet());
        }
        return List.copyOf(ordered);
    }

    private static List<String> extractSentences(SlidePayload slide) {
        List<String> sentences = new ArrayList<>();
        appendSplitSentences(slide.bodyText(), sentences);
        appendSplitSentences(slide.notesText(), sentences);
        appendSplitSentences(slide.title(), sentences);
        return sentences;
    }

    private static void appendSplitSentences(String block, List<String> target) {
        if (block == null || block.isBlank()) {
            return;
        }
        for (String part : SENTENCE_SPLIT_PATTERN.split(block)) {
            String trimmed = WHITESPACE_PATTERN.matcher(part).replaceAll(" ").trim();
            if (!trimmed.isBlank()) {
                target.add(trimmed);
            }
        }
    }

    private static List<Integer> mergeVerifiedSlide(List<Integer> existing, int matchedSlideNo) {
        if (matchedSlideNo <= 0) {
            return existing == null ? List.of() : List.copyOf(existing);
        }
        Set<Integer> merged = new LinkedHashSet<>();
        if (existing != null) {
            for (Integer n : existing) {
                if (n != null && n > 0) {
                    merged.add(n);
                }
            }
        }
        merged.add(matchedSlideNo);
        return merged.stream().sorted().toList();
    }

    private static String normalizeForMatch(String raw) {
        if (raw == null) {
            return "";
        }
        return WHITESPACE_PATTERN.matcher(raw).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static String normalizeKeyToken(String raw) {
        if (raw == null) {
            return "";
        }
        return WHITESPACE_PATTERN.matcher(raw.trim()).replaceAll(" ").toLowerCase(Locale.ROOT);
    }
}
