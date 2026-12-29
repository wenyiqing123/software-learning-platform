package edu.wfust.learning.ai.client;

import java.util.List;

public record PythonKnowledgeResponse(
        String question,
        List<PythonEntity> entities,
        List<PythonTriple> triples,
        String prompt,
        boolean hasEvidence,
        String promptTemplate,
        List<CommunitySummaryHit> communitySummaries,
        String retrievalLevel
) {
    public PythonKnowledgeResponse(
            String question,
            List<PythonEntity> entities,
            List<PythonTriple> triples,
            String prompt,
            boolean hasEvidence,
            String promptTemplate
    ) {
        this(question, entities, triples, prompt, hasEvidence, promptTemplate, List.of(), "LOW_LEVEL");
    }

    public PythonKnowledgeResponse {
        entities = entities == null ? List.of() : List.copyOf(entities);
        triples = triples == null ? List.of() : List.copyOf(triples);
        communitySummaries = communitySummaries == null ? List.of() : List.copyOf(communitySummaries);
        retrievalLevel = (retrievalLevel == null || retrievalLevel.isBlank()) ? "LOW_LEVEL" : retrievalLevel;
    }

    public record CommunitySummaryHit(
            String communityId,
            String title,
            List<String> hubEntities,
            List<String> keyRelations,
            int tripleCount,
            double score,
            String summary
    ) {
        public CommunitySummaryHit {
            hubEntities = hubEntities == null ? List.of() : List.copyOf(hubEntities);
            keyRelations = keyRelations == null ? List.of() : List.copyOf(keyRelations);
            summary = summary == null ? "" : summary;
        }
    }
}
