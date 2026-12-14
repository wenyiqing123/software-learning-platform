package edu.wfust.learning.ai.client;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PythonTriple(String subject, String predicate, String object, double score, TripleProvenance provenance) {
    public PythonTriple(String subject, String predicate, String object, double score) {
        this(subject, predicate, object, score, null);
    }

    public record TripleQualifier(String kind, String text) { }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record TripleProvenance(
            String sourceDocument,
            String section,
            List<Integer> slideNumbers,
            String evidenceQuote,
            List<TripleQualifier> qualifiers,
            String subjectId,
            String subjectName
    ) {
        public TripleProvenance(
                String sourceDocument,
                String section,
                List<Integer> slideNumbers,
                String evidenceQuote,
                List<TripleQualifier> qualifiers
        ) {
            this(sourceDocument, section, slideNumbers, evidenceQuote, qualifiers, null, null);
        }
    }
}
