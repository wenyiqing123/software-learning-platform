package edu.wfust.learning.ai.agent.routing;

import edu.wfust.learning.ai.agent.HitlProposalModels.HitlActionType;
import edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * AI 学习助手 6 类教学意图定义与总控工具组裁剪目录。
 */
public enum TutorIntent {
    CONCEPT_QA("概念辨析与图谱溯源", EnumSet.of(ToolGroup.GRAPH_EVIDENCE)),
    DOC_AUTHORING("学习文档生成与修订", EnumSet.of(ToolGroup.GRAPH_EVIDENCE, ToolGroup.WORKSPACE_FILE)),
    LOCAL_FILE_INSPECT("本机文档审阅与修订", EnumSet.of(ToolGroup.GRAPH_EVIDENCE, ToolGroup.WORKSPACE_FILE)),
    DIAGNOSIS_AND_PLAN("学情诊断与学习规划", EnumSet.of(ToolGroup.LEARNER_CONTEXT, ToolGroup.GRAPH_EVIDENCE)),
    STUDY_ACTION_HITL("学习闭环行动确认", EnumSet.of(ToolGroup.HITL_WRITE, ToolGroup.LEARNER_CONTEXT, ToolGroup.GRAPH_EVIDENCE)),
    SOCRATIC_OR_FEYNMAN("苏格拉底启发与费曼引导", EnumSet.of(ToolGroup.GRAPH_EVIDENCE, ToolGroup.LEARNER_CONTEXT));

    public static final String TOOL_CALL_LEARNER = "call_learner_context_analyst";
    public static final String TOOL_CALL_GRAPH = "call_graph_evidence_coach";

    public static final List<String> ALL_COORDINATOR_TOOLS = List.of(
            TOOL_CALL_GRAPH,
            TOOL_CALL_LEARNER,
            WorkspaceFileTools.TOOL_WRITE_FILE,
            WorkspaceFileTools.TOOL_PATCH_FILE,
            WorkspaceFileTools.TOOL_READ_FILE,
            WorkspaceFileTools.TOOL_LIST_FILES,
            HitlActionType.CREATE_LEARNING_NOTE.toolName(),
            HitlActionType.CREATE_FLASHCARD.toolName(),
            HitlActionType.ADD_STUDY_PLAN_ITEM.toolName(),
            HitlActionType.SCHEDULE_WRONG_REVIEW.toolName()
    );

    public enum ToolGroup {
        GRAPH_EVIDENCE(List.of(TOOL_CALL_GRAPH)),
        LEARNER_CONTEXT(List.of(TOOL_CALL_LEARNER)),
        WORKSPACE_FILE(List.of(
                WorkspaceFileTools.TOOL_WRITE_FILE,
                WorkspaceFileTools.TOOL_PATCH_FILE,
                WorkspaceFileTools.TOOL_READ_FILE,
                WorkspaceFileTools.TOOL_LIST_FILES
        )),
        HITL_WRITE(List.of(
                HitlActionType.CREATE_LEARNING_NOTE.toolName(),
                HitlActionType.CREATE_FLASHCARD.toolName(),
                HitlActionType.ADD_STUDY_PLAN_ITEM.toolName(),
                HitlActionType.SCHEDULE_WRONG_REVIEW.toolName()
        ));

        private final List<String> coordinatorTools;

        ToolGroup(List<String> coordinatorTools) {
            this.coordinatorTools = coordinatorTools;
        }

        public List<String> coordinatorTools() {
            return coordinatorTools;
        }
    }

    public record HintResolution(TutorIntent intent, boolean explicitPlanRequested, boolean suggestFeynmanTab) {
    }

    private final String label;
    private final Set<ToolGroup> defaultToolGroups;

    TutorIntent(String label, EnumSet<ToolGroup> defaultToolGroups) {
        this.label = label;
        this.defaultToolGroups = Collections.unmodifiableSet(EnumSet.copyOf(defaultToolGroups));
    }

    public String label() {
        return label;
    }

    public Set<ToolGroup> defaultToolGroups() {
        return defaultToolGroups;
    }

    public static Set<String> expandTools(Set<ToolGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            return Set.of();
        }
        Set<String> tools = new LinkedHashSet<>();
        for (ToolGroup group : groups) {
            if (group != null) {
                tools.addAll(group.coordinatorTools());
            }
        }
        return Set.copyOf(tools);
    }

    public static Set<String> computePrunedTools(Set<String> activeCoordinatorTools) {
        Set<String> pruned = new LinkedHashSet<>();
        for (String tool : ALL_COORDINATOR_TOOLS) {
            if (activeCoordinatorTools == null || !activeCoordinatorTools.contains(tool)) {
                pruned.add(tool);
            }
        }
        return Set.copyOf(pruned);
    }

    public static Optional<HintResolution> resolveHint(String rawHint) {
        if (rawHint == null || rawHint.isBlank()) {
            return Optional.empty();
        }
        String norm = rawHint.trim().toLowerCase(Locale.ROOT);
        if (norm.startsWith("/")) {
            norm = norm.substring(1).trim();
        }
        return switch (norm) {
            case "qa", "concept", "concept_qa" ->
                    Optional.of(new HintResolution(CONCEPT_QA, false, false));
            case "doc", "doc_authoring", "markdown" ->
                    Optional.of(new HintResolution(DOC_AUTHORING, false, false));
            case "diff", "local", "local_file", "local_file_inspect" ->
                    Optional.of(new HintResolution(LOCAL_FILE_INSPECT, false, false));
            case "diag", "diagnosis" ->
                    Optional.of(new HintResolution(DIAGNOSIS_AND_PLAN, false, false));
            case "plan", "diagnosis_and_plan" ->
                    Optional.of(new HintResolution(DIAGNOSIS_AND_PLAN, "plan".equals(norm), false));
            case "action", "hitl", "study_action_hitl" ->
                    Optional.of(new HintResolution(STUDY_ACTION_HITL, false, false));
            case "socratic", "socratic_or_feynman" ->
                    Optional.of(new HintResolution(SOCRATIC_OR_FEYNMAN, false, false));
            case "feynman" ->
                    Optional.of(new HintResolution(SOCRATIC_OR_FEYNMAN, false, true));
            default -> Optional.empty();
        };
    }

    public static TutorIntent fromCodeOrNull(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return null;
        }
        try {
            return TutorIntent.valueOf(rawCode.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
