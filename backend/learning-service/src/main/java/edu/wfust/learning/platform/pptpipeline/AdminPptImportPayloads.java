package edu.wfust.learning.platform.pptpipeline;

import edu.wfust.learning.platform.admin.AdminPayloads;
import edu.wfust.learning.platform.knowledge.PythonGraphClient;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 管理端 PPT 智能建课（事务性落库 V24 课程/章节/知识点/精读小节/DRAFT题库 + 事务外写入 Space 3）请求与响应契约。
 */
public final class AdminPptImportPayloads {
    private AdminPptImportPayloads() {
    }

    public record ContentBlockDraft(
            @Size(max = 160) String heading,
            List<String> paragraphs
    ) { }

    public record ResourceDraft(
            @Size(max = 160) String title,
            @Size(max = 500) String url,
            @Size(max = 500) String description
    ) { }

    public record KnowledgePointDraft(
            @NotBlank @Size(max = 80) String tempKey,
            @NotBlank @Size(max = 160) String title,
            @NotBlank @Size(max = 200) String graphEntity,
            @Size(max = 800) String summary,
            List<String> prerequisitesTempKeys,
            @Size(max = 160) String sectionTitle,
            List<String> objectives,
            @Valid List<ContentBlockDraft> contentBlocks,
            @Valid List<ResourceDraft> resources
    ) { }

    public record ChapterDraft(
            @NotBlank @Size(max = 120) String chapterTitle,
            @Size(max = 500) String description,
            Integer sortOrder,
            @NotEmpty @Valid List<KnowledgePointDraft> knowledgePoints
    ) { }

    public record QuestionDraft(
            @NotBlank @Size(max = 80) String knowledgePointTempKey,
            @NotBlank String questionType,
            @NotBlank @Size(max = 10000) String stem,
            @NotEmpty @Valid List<AdminPayloads.Option> options,
            @NotEmpty List<@NotBlank String> answer,
            @NotBlank @Size(max = 10000) String explanation,
            Integer difficulty
    ) { }

    public record TripleDraft(
            @NotBlank @Size(max = 200) String subject,
            @NotBlank @Size(max = 120) String predicate,
            @NotBlank @Size(max = 200) String object,
            @Size(max = 255) String sourceDocument,
            @Size(max = 200) String section,
            List<Integer> slideNumbers,
            @Size(max = 500) String evidenceQuote,
            @Size(max = 120) String subjectName
    ) { }

    public record ImportCourseRequest(
            String mode,
            Long existingCourseId,
            @NotNull Integer targetSpaceId,
            @Size(max = 40) String courseCode,
            @Size(max = 120) String courseTitle,
            @Size(max = 40) String term,
            @Size(max = 500) String description,
            @Size(max = 255) String sourceFilename,
            @Size(max = 120) String versionName,
            @NotEmpty @Valid List<ChapterDraft> chapters,
            @Valid List<QuestionDraft> questionDrafts,
            @Valid List<TripleDraft> triples
    ) { }

    public record ImportCourseResponse(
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
            List<PythonGraphClient.FailedTripleItem> failedTriples,
            List<TripleDraft> pendingExportTriples
    ) { }
}
