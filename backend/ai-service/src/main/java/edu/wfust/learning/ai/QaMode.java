package edu.wfust.learning.ai;

public enum QaMode {
    DIRECT, TRIPLES, RANKED,
    ABLATION_SORTED_SCORED, ABLATION_WITHOUT_SCORE, ABLATION_WITHOUT_SORT, ABLATION_WITHOUT_SORT_AND_SCORE,
    ABLATION_FLAT_TRIPLES, ABLATION_KGCDP_GROUPED, HYBRID_KG_PASSAGE;

    public boolean experimentOnly() { return this != DIRECT && this != TRIPLES && this != RANKED; }
    public boolean requiresRawOrder() { return this == ABLATION_WITHOUT_SORT || this == ABLATION_WITHOUT_SORT_AND_SCORE; }
    public boolean injectsScores() { return this == RANKED || this == ABLATION_SORTED_SCORED || this == ABLATION_WITHOUT_SORT; }
    public boolean isLiteratureArm() {
        return this == ABLATION_FLAT_TRIPLES || this == ABLATION_KGCDP_GROUPED || this == HYBRID_KG_PASSAGE;
    }
}
