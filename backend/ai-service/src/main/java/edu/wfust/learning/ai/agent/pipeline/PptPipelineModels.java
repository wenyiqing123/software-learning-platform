package edu.wfust.learning.ai.agent.pipeline;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 管理端 PPT 智能建课（iter2 三元组抽取 + 课程草案编排 + HITL 审校与受控落库）契约模型。
 */
public final class PptPipelineModels {
    private PptPipelineModels() {
    }

    public enum PptJobStatus {
        QUEUED,
        PARSING,
        EXTRACTING,
        DRAFTING,
        PENDING_REVIEW,
        COMMITTING,
        COMPLETED,
        DEGRADED_EXPORT_PENDING,
        FAILED,
        CANCELLED,
        EXPIRED;

        public boolean isStreamTerminal() {
            return this == PENDING_REVIEW
                    || this == COMPLETED
                    || this == DEGRADED_EXPORT_PENDING
                    || this == FAILED
                    || this == CANCELLED
                    || this == EXPIRED;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SlidePayload(
            int slideNo,
            String title,
            String bodyText,
            String notesText,
            int charCount
    ) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ParsedPptxResponse(
            String filename,
            int totalSlides,
            int parsedSlides,
            boolean truncated,
            List<SlidePayload> slides
    ) {
        public ParsedPptxResponse {
            slides = slides == null ? List.of() : List.copyOf(slides);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GraphSnapshotPayload(
            int spaceId,
            int entityCount,
            int tripleCount,
            List<String> entities,
            List<List<String>> triples
    ) {
        public GraphSnapshotPayload {
            entities = entities == null ? List.of() : List.copyOf(entities);
            triples = triples == null ? List.of() : triples.stream()
                    .filter(item -> item != null && item.size() >= 3)
                    .map(List::copyOf)
                    .toList();
        }

        public static GraphSnapshotPayload empty(int spaceId) {
            return new GraphSnapshotPayload(spaceId, 0, 0, List.of(), List.of());
        }

        public boolean isEmpty() {
            return entities.isEmpty() && triples.isEmpty();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExtractedTripleDraft(
            String id,
            String subject,
            String predicate,
            String object,
            double confidence,
            String graphStatus,
            boolean selected,
            String sourceDocument,
            String section,
            List<Integer> slideNumbers,
            String evidenceQuote,
            String subjectName,
            String evidenceStatus,
            List<String> guardFlags,
            String candidateStage,
            @JsonInclude(JsonInclude.Include.NON_NULL) String conflictDetail,
            @JsonInclude(JsonInclude.Include.NON_NULL) String canonicalSubjectSuggestion,
            @JsonInclude(JsonInclude.Include.NON_NULL) String canonicalObjectSuggestion
    ) {
        public ExtractedTripleDraft {
            slideNumbers = slideNumbers == null ? List.of() : List.copyOf(slideNumbers);
            guardFlags = guardFlags == null ? List.of() : List.copyOf(guardFlags);
        }

        public ExtractedTripleDraft(
                String id,
                String subject,
                String predicate,
                String object,
                double confidence,
                String graphStatus,
                boolean selected,
                String sourceDocument,
                String section,
                List<Integer> slideNumbers,
                String evidenceQuote,
                String subjectName,
                String evidenceStatus,
                List<String> guardFlags,
                String candidateStage
        ) {
            this(id, subject, predicate, object, confidence, graphStatus, selected,
                    sourceDocument, section, slideNumbers, evidenceQuote, subjectName,
                    evidenceStatus, guardFlags, candidateStage, null, null, null);
        }

        public ExtractedTripleDraft(
                String id,
                String subject,
                String predicate,
                String object,
                double confidence,
                String graphStatus,
                boolean selected,
                String sourceDocument,
                String section,
                List<Integer> slideNumbers,
                String evidenceQuote,
                String subjectName
        ) {
            this(id, subject, predicate, object, confidence, graphStatus, selected,
                    sourceDocument, section, slideNumbers, evidenceQuote, subjectName,
                    null, List.of(), null, null, null, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ContentBlockDraft(
            String heading,
            List<String> paragraphs
    ) {
        public ContentBlockDraft {
            paragraphs = paragraphs == null ? List.of() : List.copyOf(paragraphs);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ResourceDraft(
            String title,
            String url,
            String description
    ) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KnowledgePointDraft(
            String tempKey,
            String title,
            String graphEntity,
            String summary,
            List<String> prerequisitesTempKeys,
            String sectionTitle,
            List<String> objectives,
            List<ContentBlockDraft> contentBlocks,
            List<ResourceDraft> resources
    ) {
        public KnowledgePointDraft {
            prerequisitesTempKeys = prerequisitesTempKeys == null ? List.of() : List.copyOf(prerequisitesTempKeys);
            objectives = objectives == null ? List.of() : List.copyOf(objectives);
            contentBlocks = contentBlocks == null ? List.of() : List.copyOf(contentBlocks);
            resources = resources == null ? List.of() : List.copyOf(resources);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChapterDraft(
            String chapterTitle,
            String description,
            Integer sortOrder,
            List<KnowledgePointDraft> knowledgePoints
    ) {
        public ChapterDraft {
            knowledgePoints = knowledgePoints == null ? List.of() : List.copyOf(knowledgePoints);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OptionDraft(
            String key,
            String text
    ) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record QuestionDraft(
            String knowledgePointTempKey,
            String questionType,
            String stem,
            List<OptionDraft> options,
            List<String> answer,
            String explanation,
            Integer difficulty
    ) {
        public QuestionDraft {
            options = options == null ? List.of() : List.copyOf(options);
            answer = answer == null ? List.of() : List.copyOf(answer);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CourseDraft(
            String mode,
            Long existingCourseId,
            Integer targetSpaceId,
            String courseCode,
            String courseTitle,
            String term,
            String description,
            String sourceFilename,
            String versionName
    ) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PipelineStats(
            int totalSlides,
            int parsedSlides,
            int chunkCount,
            int rawTripleCount,
            int filteredSelfLoops,
            int deduplicatedCount,
            int existingGraphCount,
            int newTripleCount,
            int chaptersCount,
            int knowledgePointsCount,
            int questionsCount,
            long durationMs,
            int verbatimMatchedCount,
            int guardFlaggedCount,
            int recoveryCandidateCount
    ) {
        public PipelineStats(
                int totalSlides,
                int parsedSlides,
                int chunkCount,
                int rawTripleCount,
                int filteredSelfLoops,
                int deduplicatedCount,
                int existingGraphCount,
                int newTripleCount,
                int chaptersCount,
                int knowledgePointsCount,
                int questionsCount,
                long durationMs
        ) {
            this(totalSlides, parsedSlides, chunkCount, rawTripleCount, filteredSelfLoops, deduplicatedCount,
                    existingGraphCount, newTripleCount, chaptersCount, knowledgePointsCount, questionsCount, durationMs,
                    0, 0, 0);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PipelineReviewDraft(
            CourseDraft courseDraft,
            List<ChapterDraft> chapters,
            List<QuestionDraft> questionDrafts,
            List<ExtractedTripleDraft> triples,
            List<SlidePayload> slidePreviews,
            PipelineStats stats
    ) {
        public PipelineReviewDraft {
            chapters = chapters == null ? List.of() : List.copyOf(chapters);
            questionDrafts = questionDrafts == null ? List.of() : List.copyOf(questionDrafts);
            triples = triples == null ? List.of() : List.copyOf(triples);
            slidePreviews = slidePreviews == null ? List.of() : List.copyOf(slidePreviews);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CommitDraftRequest(
            CourseDraft courseDraft,
            List<ChapterDraft> chapters,
            List<QuestionDraft> questionDrafts,
            List<ExtractedTripleDraft> approvedTriples,
            List<ExtractedTripleDraft> triples
    ) {
        public List<ExtractedTripleDraft> resolvedTriples() {
            if (approvedTriples != null) {
                return approvedTriples;
            }
            return triples == null ? List.of() : triples;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FailedTripleItem(
            String subject,
            String predicate,
            String object,
            String reason
    ) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PipelineCommitOutcome(
            Long courseId,
            String courseCode,
            String courseTitle,
            int targetSpaceId,
            int chaptersCreated,
            int knowledgePointsCreated,
            int sectionsCreated,
            Long questionVersionId,
            String questionVersionStatus,
            int questionsCreated,
            String graphSyncStatus,
            String graphSyncMessage,
            int insertedVertices,
            int insertedEdges,
            int skippedDuplicates,
            List<FailedTripleItem> failedTriples,
            List<ExtractedTripleDraft> pendingExportTriples
    ) {
        public PipelineCommitOutcome {
            failedTriples = failedTriples == null ? List.of() : List.copyOf(failedTriples);
            pendingExportTriples = pendingExportTriples == null ? List.of() : List.copyOf(pendingExportTriples);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PptPipelineJob(
            String jobId,
            String adminUserId,
            PptJobStatus status,
            int progressPercent,
            String currentStage,
            String stageMessage,
            String sourceFilename,
            String subjectTag,
            int targetSpaceId,
            String traceId,
            String createdAt,
            String updatedAt,
            String expiresAt,
            String errorMessage,
            PipelineReviewDraft draft,
            PipelineCommitOutcome commitOutcome
    ) {
        public PptPipelineJob withProgress(
                PptJobStatus nextStatus,
                int nextPercent,
                String nextStage,
                String nextMessage,
                String nowIso,
                String nextError,
                PipelineReviewDraft nextDraft,
                PipelineCommitOutcome nextOutcome
        ) {
            return new PptPipelineJob(
                    jobId,
                    adminUserId,
                    nextStatus,
                    Math.max(0, Math.min(100, nextPercent)),
                    nextStage,
                    nextMessage,
                    sourceFilename,
                    subjectTag,
                    targetSpaceId,
                    traceId,
                    createdAt,
                    nowIso,
                    expiresAt,
                    nextError,
                    nextDraft != null ? nextDraft : draft,
                    nextOutcome != null ? nextOutcome : commitOutcome
            );
        }

        public PptPipelineJobSummary toSummary() {
            return new PptPipelineJobSummary(
                    jobId,
                    status,
                    progressPercent,
                    currentStage,
                    stageMessage,
                    sourceFilename,
                    subjectTag,
                    targetSpaceId,
                    createdAt,
                    updatedAt,
                    expiresAt,
                    errorMessage,
                    commitOutcome
            );
        }

        public PptPipelineJobView toView() {
            List<ExtractedTripleDraft> pending = commitOutcome != null
                    ? commitOutcome.pendingExportTriples()
                    : List.of();
            return new PptPipelineJobView(
                    jobId,
                    status,
                    progressPercent,
                    currentStage,
                    stageMessage,
                    sourceFilename,
                    subjectTag,
                    targetSpaceId,
                    traceId,
                    createdAt,
                    updatedAt,
                    expiresAt,
                    errorMessage,
                    draft,
                    commitOutcome,
                    pending
            );
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PptPipelineJobSummary(
            String jobId,
            PptJobStatus status,
            int progressPercent,
            String currentStage,
            String stageMessage,
            String sourceFilename,
            String subjectTag,
            int targetSpaceId,
            String createdAt,
            String updatedAt,
            String expiresAt,
            String errorMessage,
            PipelineCommitOutcome commitOutcome
    ) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PptPipelineJobView(
            String jobId,
            PptJobStatus status,
            int progressPercent,
            String currentStage,
            String stageMessage,
            String sourceFilename,
            String subjectTag,
            int targetSpaceId,
            String traceId,
            String createdAt,
            String updatedAt,
            String expiresAt,
            String errorMessage,
            PipelineReviewDraft draft,
            PipelineCommitOutcome commitOutcome,
            List<ExtractedTripleDraft> pendingExportTriples
    ) { }
}
