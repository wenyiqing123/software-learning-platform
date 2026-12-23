package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.QualifierInput;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.PedagogicalMove;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.TargetMissingLink;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.UnderstandingAssessmentInput;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.UnderstandingAssessmentResult;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/** Owns bounded parallel comparison and the six-arm Qwen matrix orchestration. */
final class AnswerComparisonCoordinator {
    private static final List<QaMode> PRIMARY = List.of(QaMode.DIRECT, QaMode.TRIPLES, QaMode.RANKED);
    private static final List<QaMode> ABLATIONS = List.of(QaMode.ABLATION_SORTED_SCORED, QaMode.ABLATION_WITHOUT_SCORE,
            QaMode.ABLATION_WITHOUT_SORT, QaMode.ABLATION_WITHOUT_SORT_AND_SCORE);
    static final List<QaMode> LITERATURE_ARMS = List.of(
            QaMode.DIRECT,
            QaMode.ABLATION_FLAT_TRIPLES,
            QaMode.ABLATION_KGCDP_GROUPED,
            QaMode.HYBRID_KG_PASSAGE
    );
    static final List<String> PEDAGOGICAL_STRATEGY_ARMS = List.of(
            "STRATEGY_ALWAYS_DIRECT",
            "STRATEGY_FIXED_PROBING",
            "STRATEGY_EVIDENCE_ADAPTIVE"
    );
    private static final Pattern REPEATED_STALL_OR_BAILOUT_CUE = Pattern.compile(
            "连续卡住|卡住两次|第二次卡|别再追问|不要再追问|直接帮我理清|直接讲解|还是想不到|还是不会|太难了直接讲");
    private static final Pattern FIRST_STALL_CUE = Pattern.compile(
            "卡住|没思路|给点提示|给条线索|不太确定怎么选");
    private static final Pattern FOUNDATION_WEAK_CUE = Pattern.compile(
            "零基础|完全没学过前置|先修概念还不懂");
    private final ComparisonExecutor comparisons;
    private final AnswerPreparationCoordinator preparation;
    private final AnswerExecutionCoordinator execution;
    private final RankedModelSettings rankedModelSettings;
    private final AiModelClient matrixBaseModelClient;
    private final AiModelClient matrixAdapterModelClient;
    private final GroundedRankedAnswer matrixBaseGroundedAnswer;
    private final GroundedRankedAnswer matrixAdapterGroundedAnswer;

    AnswerComparisonCoordinator(ComparisonExecutor comparisons, AnswerPreparationCoordinator preparation,
                                AnswerExecutionCoordinator execution, RankedModelSettings rankedModelSettings,
                                AiModelClient matrixBaseModelClient, AiModelClient matrixAdapterModelClient,
                                GroundedRankedAnswer matrixBaseGroundedAnswer,
                                GroundedRankedAnswer matrixAdapterGroundedAnswer) {
        this.comparisons = comparisons;
        this.preparation = preparation;
        this.execution = execution;
        this.rankedModelSettings = rankedModelSettings;
        this.matrixBaseModelClient = matrixBaseModelClient;
        this.matrixAdapterModelClient = matrixAdapterModelClient;
        this.matrixBaseGroundedAnswer = matrixBaseGroundedAnswer;
        this.matrixAdapterGroundedAnswer = matrixAdapterGroundedAnswer;
    }

    List<AnswerResponse> compare(String question, boolean includeAblations, Runnable requireConfigured) {
        requireConfigured.run();
        long deadline = comparisons.deadline();
        String comparisonId = UUID.randomUUID().toString();
        List<PendingAnswer> pending = new ArrayList<>();
        Future<AnswerSnapshot> retrieval = null;
        try {
            pending.add(submit(preparation.prepare(new AnswerRequest(question, QaMode.DIRECT), AnswerSnapshot.direct(), comparisonId), deadline));
            AnswerSnapshot snapshot;
            long retrievalStarted = System.nanoTime();
            try {
                retrieval = comparisons.submit(() -> preparation.retrieveSnapshot(question, includeAblations));
                snapshot = comparisons.await(retrieval, deadline);
            } catch (TimeoutException exception) {
                snapshot = failedSnapshot(includeAblations, retrievalStarted, AiFailure.comparisonTimeout());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                snapshot = failedSnapshot(includeAblations, retrievalStarted, AiFailure.comparisonTimeout());
            } catch (ExecutionException | RuntimeException exception) {
                AiFailure failure = exception instanceof AiFailure known ? known : AiFailure.knowledge(exception);
                snapshot = failedSnapshot(includeAblations, retrievalStarted, failure);
            }
            List<QaMode> evidenceModes = new ArrayList<>(PRIMARY.subList(1, PRIMARY.size()));
            if (includeAblations) evidenceModes.addAll(ABLATIONS);
            for (QaMode mode : evidenceModes) {
                AnswerRequest request = new AnswerRequest(question, mode);
                if (snapshot.failure() != null) {
                    pending.add(new PendingAnswer(preparation.failurePrepared(request, snapshot, comparisonId), null, snapshot.failure(), System.nanoTime()));
                    continue;
                }
                try {
                    pending.add(submit(preparation.prepare(request, snapshot, comparisonId), deadline));
                } catch (AiFailure failure) {
                    pending.add(new PendingAnswer(preparation.failurePrepared(request, snapshot, comparisonId), null, failure, System.nanoTime()));
                }
            }
            return pending.stream().map(item -> await(item, deadline)).toList();
        } finally {
            comparisons.cancel(retrieval);
            pending.forEach(item -> comparisons.cancel(item.future()));
        }
    }

    /**
     * 四篇顶刊文献四臂消融对照（共享单次检索快照，与原 PRIMARY / ABLATIONS 物理隔离）。
     */
    List<AnswerResponse> compareLiterature(String question, Runnable requireConfigured) {
        requireConfigured.run();
        long deadline = comparisons.deadline();
        String comparisonId = UUID.randomUUID().toString();
        List<PendingAnswer> pending = new ArrayList<>();
        Future<AnswerSnapshot> retrieval = null;
        try {
            pending.add(submit(preparation.prepare(new AnswerRequest(question, QaMode.DIRECT), AnswerSnapshot.direct(), comparisonId), deadline));
            AnswerSnapshot snapshot;
            long retrievalStarted = System.nanoTime();
            try {
                retrieval = comparisons.submit(() -> preparation.retrieveSnapshot(question, false));
                snapshot = comparisons.await(retrieval, deadline);
            } catch (TimeoutException exception) {
                snapshot = failedSnapshot(false, retrievalStarted, AiFailure.comparisonTimeout());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                snapshot = failedSnapshot(false, retrievalStarted, AiFailure.comparisonTimeout());
            } catch (ExecutionException | RuntimeException exception) {
                AiFailure failure = exception instanceof AiFailure known ? known : AiFailure.knowledge(exception);
                snapshot = failedSnapshot(false, retrievalStarted, failure);
            }
            for (QaMode mode : LITERATURE_ARMS.subList(1, LITERATURE_ARMS.size())) {
                AnswerRequest request = new AnswerRequest(question, mode);
                if (snapshot.failure() != null) {
                    pending.add(new PendingAnswer(preparation.failurePrepared(request, snapshot, comparisonId), null, snapshot.failure(), System.nanoTime()));
                    continue;
                }
                try {
                    pending.add(submit(preparation.prepare(request, snapshot, comparisonId), deadline));
                } catch (AiFailure failure) {
                    pending.add(new PendingAnswer(preparation.failurePrepared(request, snapshot, comparisonId), null, failure, System.nanoTime()));
                }
            }
            return pending.stream().map(item -> tagLiteratureResult(await(item, deadline))).toList();
        } finally {
            comparisons.cancel(retrieval);
            pending.forEach(item -> comparisons.cancel(item.future()));
        }
    }

    private static AnswerResponse tagLiteratureResult(AnswerResponse base) {
        if (base == null) {
            return null;
        }
        return new AnswerResponse(
                base.question(), base.mode(), base.answer(), base.entities(), base.triples(),
                base.hasEvidence(), base.latencyMs(), base.prompt(), base.error(), base.provenance(),
                base.timings(), base.usage(), base.errorCode(), base.grounding(),
                "KG_LITERATURE", base.modelVariant(), base.mode() == null ? base.resultKey() : base.mode().name(),
                base.knowledgeMatched()
        );
    }

    /**
     * 理解证据驱动的教学交互策略三臂对照（共享单次检索快照，无状态物理隔离，不触碰学生会话 Redis）。
     */
    List<AnswerResponse> comparePedagogicalStrategy(String question, Runnable requireConfigured) {
        requireConfigured.run();
        long deadline = comparisons.deadline();
        String comparisonId = UUID.randomUUID().toString();
        List<PendingPedagogicalArm> pending = new ArrayList<>(3);
        Future<AnswerSnapshot> retrieval = null;
        try {
            AnswerSnapshot snapshot;
            long retrievalStarted = System.nanoTime();
            try {
                retrieval = comparisons.submit(() -> preparation.retrieveSnapshot(question, false));
                snapshot = comparisons.await(retrieval, deadline);
            } catch (TimeoutException exception) {
                snapshot = failedSnapshot(false, retrievalStarted, AiFailure.comparisonTimeout());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                snapshot = failedSnapshot(false, retrievalStarted, AiFailure.comparisonTimeout());
            } catch (ExecutionException | RuntimeException exception) {
                AiFailure failure = exception instanceof AiFailure known ? known : AiFailure.knowledge(exception);
                snapshot = failedSnapshot(false, retrievalStarted, failure);
            }

            AnswerRequest baseReq = new AnswerRequest(question, QaMode.HYBRID_KG_PASSAGE);
            if (snapshot.failure() != null) {
                for (String armKey : PEDAGOGICAL_STRATEGY_ARMS) {
                    String variant = "STRATEGY_ALWAYS_DIRECT".equals(armKey) ? "DIRECT:DIRECT_EXPLAIN"
                            : "STRATEGY_FIXED_PROBING".equals(armKey) ? "FIXED:TARGETED_LINK_PROBE"
                            : "ADAPTIVE:UNAVAILABLE";
                    pending.add(new PendingPedagogicalArm(
                            armKey, variant, "",
                            new PendingAnswer(preparation.failurePrepared(baseReq, snapshot, comparisonId), null, snapshot.failure(), System.nanoTime())
                    ));
                }
            } else {
                String cleanBasePrompt = preparation.buildBasePrompt(
                        QaMode.HYBRID_KG_PASSAGE, baseReq.effectiveQuestion(), snapshot.knowledge());
                List<EvidenceTripleInput> triples = toEvidenceInputs(
                        snapshot.knowledge() == null ? List.of() : snapshot.knowledge().triples());
                UnderstandingAssessmentResult assessment = UnderstandingEvidenceAssessor.assess(
                        new UnderstandingAssessmentInput(
                                question, null, triples, Set.of(), List.of(), 0.50, false, false, List.of()
                        )
                );
                TargetMissingLink target = assessment.targetMissingLink();
                PedagogicalMove adaptiveMove = selectOfflineAdaptiveMove(question, triples.size(), assessment);

                // Arm 1: 固定直接解释
                pending.add(new PendingPedagogicalArm(
                        "STRATEGY_ALWAYS_DIRECT",
                        "DIRECT:DIRECT_EXPLAIN",
                        cleanBasePrompt,
                        submit(preparation.prepareWithPedagogicalInstruction(
                                baseReq, snapshot, comparisonId, cleanBasePrompt,
                                buildDirectArmInstruction()), deadline)
                ));
                // Arm 2: 固定持续追问（忽略高负荷卡壳与高掌握状态）
                pending.add(new PendingPedagogicalArm(
                        "STRATEGY_FIXED_PROBING",
                        "FIXED:TARGETED_LINK_PROBE",
                        cleanBasePrompt,
                        submit(preparation.prepareWithPedagogicalInstruction(
                                baseReq, snapshot, comparisonId, cleanBasePrompt,
                                buildFixedProbingArmInstruction(target)), deadline)
                ));
                // Arm 3: 理解证据与交互负荷自适应
                pending.add(new PendingPedagogicalArm(
                        "STRATEGY_EVIDENCE_ADAPTIVE",
                        "ADAPTIVE:" + adaptiveMove.name(),
                        cleanBasePrompt,
                        submit(preparation.prepareWithPedagogicalInstruction(
                                baseReq, snapshot, comparisonId, cleanBasePrompt,
                                buildAdaptiveArmInstruction(adaptiveMove, target, assessment)), deadline)
                ));
            }

            return pending.stream()
                    .map(arm -> tagPedagogicalResult(
                            await(arm.pending(), deadline), arm.cleanBasePrompt(), arm.resultKey(), arm.variantTag()))
                    .toList();
        } finally {
            comparisons.cancel(retrieval);
            pending.forEach(arm -> comparisons.cancel(arm.pending().future()));
        }
    }

    private static PedagogicalMove selectOfflineAdaptiveMove(
            String question,
            int tripleCount,
            UnderstandingAssessmentResult assessment
    ) {
        String q = question == null ? "" : question.trim();
        if (REPEATED_STALL_OR_BAILOUT_CUE.matcher(q).find()) {
            return PedagogicalMove.BUDGET_BAILOUT_EXPLAIN;
        }
        if (FOUNDATION_WEAK_CUE.matcher(q).find()) {
            return PedagogicalMove.FOUNDATION_EXPLAIN_THEN_CHECK;
        }
        if (!assessment.misconceptions().isEmpty() || FIRST_STALL_CUE.matcher(q).find()) {
            return PedagogicalMove.CONTRASTIVE_CHOICE_HINT;
        }
        int requiredVerified = Math.max(1, Math.min(2, tripleCount));
        if (assessment.singleFactLookup()
                || assessment.explicitUnderstoodConfirmed()
                || assessment.verifiedLinkKeys().size() >= requiredVerified
                || assessment.understandingScore() >= 0.70) {
            return PedagogicalMove.DIRECT_EXPLAIN;
        }
        if (assessment.targetMissingLink() != null) {
            return PedagogicalMove.TARGETED_LINK_PROBE;
        }
        return PedagogicalMove.DIRECT_EXPLAIN;
    }

    private static String buildDirectArmInstruction() {
        return "[教学策略 · 固定直接解释] 请直接依据上述课程知识图谱证据给出完整、结构清晰的核心结论与分点原理解析，并在句末标注 `[序号]` 引文，末尾不追加反问。";
    }

    private static String buildFixedProbingArmInstruction(TargetMissingLink target) {
        String focus = target == null ? "核心概念关联"
                : "「" + target.subject() + "」与「" + target.object() + "」之间的机制";
        return "[教学策略 · 固定持续追问] 无论学生是否已表达掌握或多次卡壳，均严禁直接给出完整标准结论；请仅给出简短思考方向并围绕"
                + focus + "提出 1～2 个苏格拉底启发反问（以“？”结尾，不超过 220 字）。";
    }

    private static String buildAdaptiveArmInstruction(
            PedagogicalMove move,
            TargetMissingLink target,
            UnderstandingAssessmentResult assessment
    ) {
        return switch (move) {
            case TARGETED_LINK_PROBE -> "[教学策略 · 遗漏联系定点单问] 学生已具备部分概念认知但尚未建立关键桥接联系。请先用 1 句话肯定已提及的概念基础，再严格聚焦"
                    + (target == null ? "核心图谱关联" : "图谱证据 [" + target.tripleIndex() + "]（「" + target.subject()
                    + "」如何通过“" + target.predicate() + "”关联到「" + target.object() + "」，暂不替学生直接说出最终结论句）")
                    + "，仅提出唯一 1 个单跳启发问题（以“？”结尾，控制在 220 字内）。";
            case CONTRASTIVE_CHOICE_HINT -> "[教学策略 · 二选一线索辨析] 检测到概念关系偏差或单次卡壳（"
                    + (assessment.misconceptions().isEmpty() ? "思路受阻" : assessment.misconceptions().getFirst().summary())
                    + "）。请直接引用关键图谱证据"
                    + (target == null ? "" : " [" + target.tripleIndex() + "]")
                    + "作为跳板，给出低负荷二选一判断线索并保留 1 个二选一问号（控制在 240 字内）。";
            case FOUNDATION_EXPLAIN_THEN_CHECK -> "[教学策略 · 垫脚石讲解与微确认] 学生先修基础薄弱，请每段不超过 3 个要点先用直觉语言讲清前置概念与核心结论（附 `[序号]`），末尾仅附 1 句低门槛理解确认。";
            case BUDGET_BAILOUT_EXPLAIN -> "[教学策略 · 交互负荷预算熔断直讲] 学生已连续卡壳，立即停止继续追问！先温和肯定尝试，随后直接给出结构完整的图谱循证解析（附 `[序号]`）"
                    + (target == null ? "" : "，并用加粗要点重点讲清「" + target.subject() + " — " + target.predicate() + " — " + target.object() + "」")
                    + "，末尾不再反问。";
            case DIRECT_EXPLAIN -> "[教学策略 · 熟练掌握直接归纳] 学生已准确建立核心知识联系或询问单点事实，避免画蛇添足反问；请直接确认其正确推理，并给出精炼高阶归纳、边界条件与 `[序号]` 引文。";
        };
    }

    private static List<EvidenceTripleInput> toEvidenceInputs(List<PythonTriple> triples) {
        if (triples == null || triples.isEmpty()) {
            return List.of();
        }
        List<EvidenceTripleInput> out = new ArrayList<>(Math.min(8, triples.size()));
        for (int i = 0; i < Math.min(8, triples.size()); i++) {
            PythonTriple t = triples.get(i);
            if (t == null) {
                continue;
            }
            String quote = (t.provenance() != null && t.provenance().evidenceQuote() != null)
                    ? t.provenance().evidenceQuote() : "";
            List<QualifierInput> quals = (t.provenance() == null || t.provenance().qualifiers() == null)
                    ? List.of()
                    : t.provenance().qualifiers().stream()
                    .filter(q -> q != null && q.text() != null && !q.text().isBlank())
                    .map(q -> new QualifierInput(q.kind(), q.text()))
                    .toList();
            out.add(new EvidenceTripleInput(i + 1, t.subject(), t.predicate(), t.object(), quote, quals));
        }
        return List.copyOf(out);
    }

    private static AnswerResponse tagPedagogicalResult(
            AnswerResponse base,
            String cleanBasePrompt,
            String resultKey,
            String variantTag
    ) {
        if (base == null) {
            return null;
        }
        return new AnswerResponse(
                base.question(), base.mode(), base.answer(), base.entities(), base.triples(),
                base.hasEvidence(), base.latencyMs(), cleanBasePrompt, base.error(), base.provenance(),
                base.timings(), base.usage(), base.errorCode(), base.grounding(),
                "PEDAGOGICAL_STRATEGY", variantTag, resultKey,
                base.knowledgeMatched()
        );
    }

    private record PendingPedagogicalArm(
            String resultKey,
            String variantTag,
            String cleanBasePrompt,
            PendingAnswer pending
    ) {
    }

    List<AnswerResponse> compareQwenMatrix(String question) {
        if (rankedModelSettings == null) throw matrixUnavailable();
        rankedModelSettings.requireMatrixConfigured();
        if (matrixBaseModelClient == null || matrixAdapterModelClient == null
                || matrixBaseGroundedAnswer == null || matrixAdapterGroundedAnswer == null) throw matrixUnavailable();
        requireMatrixModel(matrixBaseModelClient, rankedModelSettings.baseModel());
        requireMatrixModel(matrixAdapterModelClient, rankedModelSettings.modelSettings().model());
        long deadline = comparisons.deadline();
        String comparisonId = UUID.randomUUID().toString();
        AnswerSnapshot snapshot = preparation.retrieveSnapshot(question, false);
        List<AnswerResponse> results = new ArrayList<>(6);
        for (String variant : List.of("BASE", "LORA")) {
            AiModelClient model = "BASE".equals(variant) ? matrixBaseModelClient : matrixAdapterModelClient;
            for (QaMode mode : PRIMARY) {
                AnswerRequest request = new AnswerRequest(question, mode);
                AnswerService.PreparedAnswer prepared = mode != QaMode.DIRECT && snapshot.failure() != null
                        ? preparation.failurePrepared(request, snapshot, comparisonId)
                        : preparation.matrixPrepared(question, snapshot, comparisonId, mode, variant, model);
                if (mode != QaMode.DIRECT && snapshot.failure() != null) {
                    results.add(execution.matrixError(prepared, snapshot.failure(), 0, variant));
                    continue;
                }
                if (comparisons.expired(deadline)) {
                    results.add(execution.matrixError(prepared, AiFailure.comparisonTimeout(), 0, variant));
                    continue;
                }
                long started = System.nanoTime();
                try {
                    results.add(comparisons.submit(() -> execution.executeMatrix(prepared, variant, true))
                            .get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS));
                } catch (TimeoutException exception) {
                    results.add(execution.matrixError(prepared, AiFailure.comparisonTimeout(), AnswerService.elapsedMs(started), variant));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    results.add(execution.matrixError(prepared, AiFailure.comparisonTimeout(), AnswerService.elapsedMs(started), variant));
                } catch (ExecutionException exception) {
                    AiFailure failure = exception.getCause() instanceof AiFailure known ? known : AiFailure.model(exception.getCause());
                    results.add(execution.matrixError(prepared, failure, AnswerService.elapsedMs(started), variant));
                }
            }
        }
        return List.copyOf(results);
    }

    private PendingAnswer submit(AnswerService.PreparedAnswer prepared, long deadline) {
        long startedAt = System.nanoTime();
        if (comparisons.expired(deadline)) return new PendingAnswer(prepared, null, AiFailure.comparisonTimeout(), startedAt);
        try { return new PendingAnswer(prepared, comparisons.submit(() -> execution.execute(prepared, true)), null, startedAt); }
        catch (AiFailure failure) { return new PendingAnswer(prepared, null, failure, startedAt); }
    }

    private AnswerResponse await(PendingAnswer pending, long deadline) {
        AiFailure failure = pending.failure();
        if (failure == null) {
            try { return comparisons.await(pending.future(), deadline); }
            catch (TimeoutException exception) { failure = AiFailure.comparisonTimeout(); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); failure = AiFailure.comparisonTimeout(); }
            catch (ExecutionException exception) { failure = AiFailure.model(exception); }
        }
        long generationMs = pending.future() == null ? 0 : AnswerService.elapsedMs(pending.startedAt());
        return execution.failure(pending.prepared(), failure, generationMs);
    }

    private AnswerSnapshot failedSnapshot(boolean rawOrder, long startedAt, AiFailure failure) {
        return new AnswerSnapshot(null, null, UUID.randomUUID().toString(), AnswerService.elapsedMs(startedAt), failure,
                rawOrder ? 0 : 20, rawOrder);
    }

    private void requireMatrixModel(AiModelClient client, String expectedModel) {
        if (!client.settings().model().equals(expectedModel)) throw matrixUnavailable();
        client.requireConfigured();
    }

    private AiFailure matrixUnavailable() {
        return new AiFailure(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                "QWEN_MATRIX_UNAVAILABLE", "本地 Qwen 基座/LoRA 对照配置暂不可用。", false);
    }

    private record PendingAnswer(AnswerService.PreparedAnswer prepared, Future<AnswerResponse> future,
                                 AiFailure failure, long startedAt) { }
}
