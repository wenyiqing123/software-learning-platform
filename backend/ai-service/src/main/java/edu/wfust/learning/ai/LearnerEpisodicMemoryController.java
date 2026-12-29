package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.DialogueMasteryTrajectoryModels.DialogueTrajectorySnapshot;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.EpisodicMemorySnapshot;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.VerificationOutcome;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学生端跨会话迷思情景记忆透明查看、确定性微测同步与一键遗忘接口。
 * 严格限定当前登录 STUDENT 访问本人单键账本，遵循 UNESCO 教育 AI 透明可控与数据最小化原则。
 */
@RestController
@RequestMapping("/api/ai/memory")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class LearnerEpisodicMemoryController {

    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;
    private final AclSafeRedisDialogueTrajectoryStore dialogueTrajectoryStore;

    public LearnerEpisodicMemoryController(AclSafeRedisEpisodicMemoryStore episodicMemoryStore) {
        this(episodicMemoryStore, null);
    }

    @Autowired
    public LearnerEpisodicMemoryController(
            AclSafeRedisEpisodicMemoryStore episodicMemoryStore,
            AclSafeRedisDialogueTrajectoryStore dialogueTrajectoryStore
    ) {
        this.episodicMemoryStore = episodicMemoryStore;
        this.dialogueTrajectoryStore = dialogueTrajectoryStore;
    }

    @GetMapping
    public EpisodicMemorySnapshot getMemory(Authentication authentication) {
        return episodicMemoryStore.loadSnapshot(resolveUserId(authentication));
    }

    @PostMapping("/interaction")
    public MemoryInteractionResponse recordInteraction(
            @Valid @RequestBody MemoryInteractionRequest request,
            Authentication authentication
    ) {
        String userId = resolveUserId(authentication);
        String subject = request.subject() == null ? "" : request.subject().trim();
        String predicate = request.predicate() == null ? "" : request.predicate().trim();
        String object = request.object() == null ? "" : request.object().trim();

        if (request.correct()) {
            String tripleKey = UnderstandingEvidenceAssessor.tripleKey(subject, predicate, object);
            VerificationOutcome outcome = episodicMemoryStore.recordVerification(userId, tripleKey);
            EpisodicMemorySnapshot snap = outcome.snapshot();
            return new MemoryInteractionResponse(
                    outcome.graduatedThisTurn(),
                    snap.activeEntries().size(),
                    snap.totalGraduatedCount(),
                    snap
            );
        }

        EpisodicMemorySnapshot snap = episodicMemoryStore.recordMisconception(
                userId,
                subject,
                predicate,
                object,
                request.knowledgePoint(),
                MisconceptionSource.fromCode(request.source())
        );
        return new MemoryInteractionResponse(
                false,
                snap.activeEntries().size(),
                snap.totalGraduatedCount(),
                snap
        );
    }

    @DeleteMapping("/{entryId}")
    public EpisodicMemorySnapshot deleteEntry(
            @PathVariable("entryId") @Size(max = 64) String entryId,
            Authentication authentication
    ) {
        return episodicMemoryStore.removeEntry(resolveUserId(authentication), entryId);
    }

    @DeleteMapping
    public EpisodicMemorySnapshot clearAll(Authentication authentication) {
        return episodicMemoryStore.clearAll(resolveUserId(authentication));
    }

    @GetMapping("/dialogue-trajectory")
    public DialogueTrajectorySnapshot getDialogueTrajectory(Authentication authentication) {
        if (dialogueTrajectoryStore == null) {
            return new DialogueTrajectorySnapshot(java.util.List.of(), 0,
                    edu.wfust.learning.ai.agent.memory.DialogueMasteryTrajectoryModels.METHODOLOGY_NOTE, "");
        }
        return dialogueTrajectoryStore.loadSnapshot(resolveUserId(authentication));
    }

    @DeleteMapping("/dialogue-trajectory")
    public DialogueTrajectorySnapshot clearDialogueTrajectory(Authentication authentication) {
        if (dialogueTrajectoryStore == null) {
            return new DialogueTrajectorySnapshot(java.util.List.of(), 0,
                    edu.wfust.learning.ai.agent.memory.DialogueMasteryTrajectoryModels.METHODOLOGY_NOTE, "");
        }
        return dialogueTrajectoryStore.clearAll(resolveUserId(authentication));
    }

    private static String resolveUserId(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return "__anon__";
        }
        return authentication.getName().trim();
    }

    public record MemoryInteractionRequest(
            @NotBlank(message = "主实体不能为空")
            @Size(max = 120, message = "主实体长度不能超过 120 个字符") String subject,
            @NotBlank(message = "关系谓词不能为空")
            @Size(max = 80, message = "关系谓词长度不能超过 80 个字符") String predicate,
            @NotBlank(message = "宾实体不能为空")
            @Size(max = 120, message = "宾实体长度不能超过 120 个字符") String object,
            @Size(max = 100, message = "知识点长度不能超过 100 个字符") String knowledgePoint,
            boolean correct,
            @Size(max = 48, message = "来源标识长度不能超过 48 个字符") String source
    ) {
    }

    public record MemoryInteractionResponse(
            boolean graduated,
            int activeCount,
            int totalGraduatedCount,
            EpisodicMemorySnapshot snapshot
    ) {
    }
}
