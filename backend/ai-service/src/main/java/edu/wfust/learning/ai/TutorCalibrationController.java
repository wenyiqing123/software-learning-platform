package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.ai.agent.scaffold.AclSafeRedisScaffoldStateStore;
import edu.wfust.learning.common.pedagogy.MetacognitiveCalibrationEvaluator;
import edu.wfust.learning.common.pedagogy.MetacognitiveCalibrationEvaluator.CalibrationQuadrant;
import edu.wfust.learning.common.pedagogy.MetacognitiveCalibrationEvaluator.CalibrationResult;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 学习判断（JOL）把握度自评与 10 秒脱辅微测校准接口：
 * 量化主观把握度与脱辅辨析结果之间的偏差，识别流畅性错觉并将漏记三元组自动排入后续追问补链。
 */
@RestController
@RequestMapping("/api/ai/tutor")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class TutorCalibrationController {

    private final AclSafeRedisScaffoldStateStore scaffoldStateStore;
    private final AgentObservabilityStore observabilityStore;
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;

    @Autowired
    public TutorCalibrationController(
            ObjectProvider<AclSafeRedisScaffoldStateStore> scaffoldStoreProvider,
            ObjectProvider<AgentObservabilityStore> observabilityProvider,
            ObjectProvider<AclSafeRedisEpisodicMemoryStore> episodicMemoryProvider
    ) {
        this(
                scaffoldStoreProvider == null ? null : scaffoldStoreProvider.getIfAvailable(),
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable(),
                episodicMemoryProvider == null ? null : episodicMemoryProvider.getIfAvailable()
        );
    }

    public TutorCalibrationController(
            AclSafeRedisScaffoldStateStore scaffoldStateStore,
            AgentObservabilityStore observabilityStore
    ) {
        this(scaffoldStateStore, observabilityStore, null);
    }

    public TutorCalibrationController(
            AclSafeRedisScaffoldStateStore scaffoldStateStore,
            AgentObservabilityStore observabilityStore,
            AclSafeRedisEpisodicMemoryStore episodicMemoryStore
    ) {
        this.scaffoldStateStore = scaffoldStateStore;
        this.observabilityStore = observabilityStore;
        this.episodicMemoryStore = episodicMemoryStore;
    }

    @PostMapping("/jol-calibration")
    public JolCalibrationResponse submitCalibration(
            @Valid @RequestBody JolCalibrationRequest request,
            Authentication authentication
    ) {
        TestedTriple triple = request.testedTriple();
        String subject = triple == null || triple.subject() == null ? "" : triple.subject().trim();
        String predicate = triple == null || triple.predicate() == null ? "" : triple.predicate().trim();
        String object = triple == null || triple.object() == null ? "" : triple.object().trim();

        CalibrationResult evaluated = MetacognitiveCalibrationEvaluator.evaluate(
                request.confidencePercent(),
                request.correct(),
                subject,
                predicate,
                object
        );

        boolean gapQueued = false;
        String userId = resolveUserId(authentication);
        boolean validTriple = !subject.isEmpty() && !predicate.isEmpty() && !object.isEmpty();
        boolean validUser = !userId.isEmpty() && !"__anon__".equals(userId);
        if (evaluated.shouldQueueRemediation() && validTriple && validUser) {
            String tripleKey = UnderstandingEvidenceAssessor.tripleKey(subject, predicate, object);
            if (scaffoldStateStore != null) {
                try {
                    scaffoldStateStore.saveRecentFeynmanGaps(userId, request.knowledgePoint().trim(), List.of(tripleKey));
                    gapQueued = true;
                } catch (RuntimeException ignored) {
                    // 缓存写入异常静默降级，不阻塞校准反馈
                }
            }
            if (episodicMemoryStore != null) {
                try {
                    MisconceptionSource src = evaluated.quadrant() == CalibrationQuadrant.ILLUSION_OF_COMPETENCE
                            ? MisconceptionSource.JOL_ILLUSION
                            : MisconceptionSource.JOL_GAP;
                    episodicMemoryStore.recordMisconception(
                            userId, subject, predicate, object, request.knowledgePoint().trim(), src
                    );
                } catch (RuntimeException ignored) {
                    // 情景记忆异常静默降级
                }
            }
        } else if (request.correct() && validTriple && validUser && episodicMemoryStore != null) {
            try {
                String tripleKey = UnderstandingEvidenceAssessor.tripleKey(subject, predicate, object);
                episodicMemoryStore.recordVerification(userId, tripleKey);
            } catch (RuntimeException ignored) {
                // 情景记忆验证异常静默降级
            }
        }

        if (observabilityStore != null) {
            observabilityStore.recordJolCalibration(
                    evaluated.quadrant(),
                    request.correct(),
                    evaluated.absoluteError(),
                    evaluated.brierScore()
            );
        }

        return new JolCalibrationResponse(
                evaluated.quadrant().name(),
                evaluated.quadrantLabel(),
                evaluated.confidence(),
                evaluated.signedBias(),
                evaluated.absoluteError(),
                evaluated.brierScore(),
                evaluated.feedbackMessage(),
                gapQueued
        );
    }

    private static String resolveUserId(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return "__anon__";
        }
        return authentication.getName().trim();
    }

    public record TestedTriple(
            @Size(max = 120, message = "主实体长度不能超过 120 个字符") String subject,
            @Size(max = 80, message = "关系谓词长度不能超过 80 个字符") String predicate,
            @Size(max = 120, message = "宾实体长度不能超过 120 个字符") String object
    ) {
    }

    public record JolCalibrationRequest(
            @Size(max = 64, message = "sessionId 长度不能超过 64 个字符") String sessionId,
            @NotBlank(message = "knowledgePoint 不能为空")
            @Size(max = 100, message = "knowledgePoint 长度不能超过 100 个字符") String knowledgePoint,
            @Min(value = 0, message = "把握度不能小于 0")
            @Max(value = 100, message = "把握度不能大于 100") int confidencePercent,
            boolean correct,
            @Valid TestedTriple testedTriple
    ) {
    }

    public record JolCalibrationResponse(
            String quadrant,
            String quadrantLabel,
            double confidence,
            double signedBias,
            double absoluteError,
            double brierScore,
            String feedbackMessage,
            boolean gapQueuedForFollowUp
    ) {
    }
}
