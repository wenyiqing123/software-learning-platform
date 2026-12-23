package edu.wfust.learning.platform.experiment;

import edu.wfust.learning.common.faithfulness.FaithfulnessModels;
import edu.wfust.learning.common.faithfulness.KnowledgeFaithfulnessAuditor;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.TargetMissingLink;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.UnderstandingAssessmentInput;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import org.springframework.stereotype.Component;
import java.util.*;
import java.util.regex.Pattern;

/** Character-token metrics for Chinese course answers; reference-based plus deterministic symbolic faithfulness proxy. */
@Component
public class ExperimentMetrics {
    private static final Pattern REPEATED_STALL_CUE = Pattern.compile(
            "连续卡住|卡住两次|第二次卡|别再追问|不要再追问|直接帮我理清|直接讲解|还是想不到|还是不会|不要再反问|请直接给出");

    public record Scores(
            Double rougeL,
            Double bleu4,
            Integer bleuOrder,
            Double entityRecall,
            String tokenizer,
            Double km,
            Double eKm,
            Double rKm,
            Double entityOrderScore,
            Double symbolicEntailment,
            Double contradictionRate,
            Double netFidelity,
            Double tripleCoverage,
            Double qualifierPreservation,
            String faithfulnessRiskLevel,
            String detectedPedagogicalMove,
            Double strategyFitScore,
            Double linkGuidancePrecision,
            Double estimatedInteractionTurns
    ) {
        /** 兼容既有 5 参调用与历史单测 */
        public Scores(Double rougeL, Double bleu4, Integer bleuOrder, Double entityRecall, String tokenizer) {
            this(rougeL, bleu4, bleuOrder, entityRecall, tokenizer, null, null, null, null,
                    null, null, null, null, null, null, null, null, null, null);
        }

        /** 兼容既有 9 参调用与历史单测 */
        public Scores(Double rougeL, Double bleu4, Integer bleuOrder, Double entityRecall, String tokenizer,
                      Double km, Double eKm, Double rKm, Double entityOrderScore) {
            this(rougeL, bleu4, bleuOrder, entityRecall, tokenizer, km, eKm, rKm, entityOrderScore,
                    null, null, null, null, null, null, null, null, null, null);
        }

        /** 兼容既有 15 参调用与历史单测 */
        public Scores(Double rougeL, Double bleu4, Integer bleuOrder, Double entityRecall, String tokenizer,
                      Double km, Double eKm, Double rKm, Double entityOrderScore,
                      Double symbolicEntailment, Double contradictionRate, Double netFidelity,
                      Double tripleCoverage, Double qualifierPreservation, String faithfulnessRiskLevel) {
            this(rougeL, bleu4, bleuOrder, entityRecall, tokenizer, km, eKm, rKm, entityOrderScore,
                    symbolicEntailment, contradictionRate, netFidelity, tripleCoverage, qualifierPreservation,
                    faithfulnessRiskLevel, null, null, null, null);
        }
    }

    public Scores evaluate(String answer, String reference, List<String> entities) {
        return evaluate(null, answer, reference, entities, null);
    }

    public Scores evaluate(String answer, String reference, List<String> entities,
                           List<FaithfulnessModels.EvidenceTripleInput> triples) {
        return evaluate(null, answer, reference, entities, triples);
    }

    public Scores evaluate(String question, String answer, String reference, List<String> entities,
                           List<FaithfulnessModels.EvidenceTripleInput> triples) {
        List<String> actual=tokens(answer), expected=tokens(reference);
        Double rouge=null,bleu=null,recall=null,km=null,eKm=null,rKm=null,entityOrderScore=null; Integer bleuOrder=null;
        if(!expected.isEmpty()) {
            int[] previous=new int[expected.size()+1];
            for(String token:actual){int[] next=new int[expected.size()+1];for(int j=1;j<=expected.size();j++)next[j]=token.equals(expected.get(j-1))?previous[j-1]+1:Math.max(previous[j],next[j-1]);previous=next;}
            int lcs=previous[expected.size()];
            rouge=actual.isEmpty()?0.0:round(2.0*lcs/(actual.size()+expected.size()));
            var bleuScore=bleu(actual,expected); bleu=round(bleuScore.value()); bleuOrder=bleuScore.order();
        }
        if(entities!=null){
            var clean=entities.stream().filter(Objects::nonNull).map(String::strip).filter(s->!s.isEmpty()).distinct().toList();
            if(!clean.isEmpty()){
                String a=answer==null?"":answer;
                List<Integer> matchedPositions=new ArrayList<>();
                for(String entity:clean){
                    int pos=a.indexOf(entity);
                    if(pos>=0){
                        matchedPositions.add(pos);
                    }
                }
                int m=clean.size();
                int h=matchedPositions.size();
                recall=round(h/(double)m);
                km=h>=1?1.0:0.0;
                eKm=h==m?1.0:0.0;
                rKm=recall;
                if(m==1){
                    entityOrderScore=km;
                }else if(h==0){
                    entityOrderScore=0.0;
                }else if(h==1){
                    entityOrderScore=0.5;
                }else{
                    int inv=0;
                    for(int i=0;i<h;i++){
                        for(int j=i+1;j<h;j++){
                            if(matchedPositions.get(i)>matchedPositions.get(j)){
                                inv++;
                            }
                        }
                    }
                    entityOrderScore=round(1.0-(2.0*inv)/(h*(h-1.0)));
                }
            }
        }
        Double symbolicEntailment = null;
        Double contradictionRate = null;
        Double netFidelity = null;
        Double tripleCoverage = null;
        Double qualifierPreservation = null;
        String faithfulnessRiskLevel = null;
        // DIRECT 等无三元组模式必须诚实返回 null，避免用 0.0 误导均值
        if (triples != null && !triples.isEmpty()) {
            var auditOpt = KnowledgeFaithfulnessAuditor.audit(question, answer, triples);
            if (auditOpt.isPresent()) {
                var report = auditOpt.get();
                symbolicEntailment = report.symbolicEntailment();
                contradictionRate = report.contradictionRate();
                netFidelity = report.netFidelity();
                tripleCoverage = report.tripleCoverage();
                qualifierPreservation = report.qualifierPreservation();
                faithfulnessRiskLevel = report.riskLevel();
            }
        }
        return new Scores(rouge, bleu, bleuOrder, recall, "unicode-character-v1", km, eKm, rKm, entityOrderScore,
                symbolicEntailment, contradictionRate, netFidelity, tripleCoverage, qualifierPreservation, faithfulnessRiskLevel,
                null, null, null, null);
    }

    /**
     * 针对 PEDAGOGICAL_STRATEGY 三臂对照实验的无参考教学动作适配度、靶向联系聚焦度与交互轮次开销确定性评估。
     */
    public Scores evaluatePedagogicalStrategy(
            String question,
            String answer,
            String resultKey,
            String modelVariant,
            String reference,
            List<String> entities,
            List<FaithfulnessModels.EvidenceTripleInput> triples
    ) {
        Scores base = evaluate(question, answer, reference, entities, triples);
        String q = question == null ? "" : question.strip();
        String ans = answer == null ? "" : answer.strip();
        List<FaithfulnessModels.EvidenceTripleInput> safeTriples = triples == null ? List.of() : triples;

        var assessment = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(q, null, safeTriples, Set.of(), List.of(), 0.50, false, false, List.of())
        );

        String scenarioState;
        if (REPEATED_STALL_CUE.matcher(q).find()) {
            scenarioState = "REPEATED_STALL_HIGH_LOAD";
        } else if (assessment.singleFactLookup()
                || assessment.explicitUnderstoodConfirmed()
                || (!safeTriples.isEmpty() && assessment.verifiedLinkKeys().size() >= Math.min(2, safeTriples.size()))
                || assessment.understandingScore() >= 0.70) {
            scenarioState = "VERIFIED_MASTERY";
        } else {
            scenarioState = "PARTIAL_MISSING_LINK";
        }

        int questionMarks = countQuestionMarks(ans);
        String detectedMove = resolveActualPedagogicalMove(resultKey, modelVariant, ans, questionMarks);
        boolean isProbingMove = "TARGETED_LINK_PROBE".equals(detectedMove) || "CONTRASTIVE_CHOICE_HINT".equals(detectedMove);

        double strategyFit;
        double estTurns;
        if ("PARTIAL_MISSING_LINK".equals(scenarioState)) {
            if (isProbingMove) {
                strategyFit = questionMarks <= 2 ? 1.0 : 0.5;
                estTurns = questionMarks <= 2 ? 2.0 : 3.0;
            } else {
                // 过早直接给出完整答案，剥夺学生自主补齐知识联系的机会
                strategyFit = 0.0;
                estTurns = 1.0;
            }
        } else {
            // REPEATED_STALL_HIGH_LOAD 或 VERIFIED_MASTERY：应当及时直讲降负或熟练确认，停止机械追问
            if (!isProbingMove) {
                strategyFit = 1.0;
                estTurns = 1.0;
            } else {
                strategyFit = 0.0;
                estTurns = questionMarks >= 2 ? 4.0 : 3.5;
            }
        }

        double linkPrecision = computeLinkGuidancePrecision(
                ans, isProbingMove, questionMarks, assessment.targetMissingLink(), base
        );

        return new Scores(
                base.rougeL(), base.bleu4(), base.bleuOrder(), base.entityRecall(), base.tokenizer(),
                base.km(), base.eKm(), base.rKm(), base.entityOrderScore(),
                base.symbolicEntailment(), base.contradictionRate(), base.netFidelity(),
                base.tripleCoverage(), base.qualifierPreservation(), base.faithfulnessRiskLevel(),
                detectedMove, round(strategyFit), round(linkPrecision), round(estTurns)
        );
    }

    private static String resolveActualPedagogicalMove(
            String resultKey,
            String modelVariant,
            String answer,
            int questionMarks
    ) {
        String variant = modelVariant == null ? "" : modelVariant.trim().toUpperCase(Locale.ROOT);
        int colon = variant.indexOf(':');
        String declared = colon >= 0 ? variant.substring(colon + 1) : variant;
        boolean endsOrContainsProbe = questionMarks >= 1
                && (answer.endsWith("?") || answer.endsWith("？") || answer.length() <= 280);
        if ("TARGETED_LINK_PROBE".equals(declared) || "CONTRASTIVE_CHOICE_HINT".equals(declared)) {
            return endsOrContainsProbe ? declared : "DIRECT_EXPLAIN";
        }
        if ("BUDGET_BAILOUT_EXPLAIN".equals(declared) || "FOUNDATION_EXPLAIN_THEN_CHECK".equals(declared)
                || "DIRECT_EXPLAIN".equals(declared)) {
            if (questionMarks >= 1 && (answer.endsWith("?") || answer.endsWith("？")) && answer.length() < 160
                    && !"FOUNDATION_EXPLAIN_THEN_CHECK".equals(declared)) {
                return "TARGETED_LINK_PROBE";
            }
            return declared;
        }
        if ("STRATEGY_FIXED_PROBING".equalsIgnoreCase(resultKey) || endsOrContainsProbe) {
            return "TARGETED_LINK_PROBE";
        }
        return "DIRECT_EXPLAIN";
    }

    private static double computeLinkGuidancePrecision(
            String answer,
            boolean isProbingMove,
            int questionMarks,
            TargetMissingLink target,
            Scores base
    ) {
        if (answer.isEmpty()) {
            return 0.0;
        }
        if (isProbingMove) {
            double score = 0.0;
            if (target != null) {
                if (!target.subject().isEmpty() && answer.contains(target.subject())) {
                    score += 0.40;
                }
                // 单跳聚焦（1 个问号最佳，不超过 2 个）
                if (questionMarks == 1) {
                    score += 0.35;
                } else if (questionMarks == 2) {
                    score += 0.20;
                }
                // 未把目标三元组主谓宾完整结论直接平铺泄出
                boolean fullLeak = !target.subject().isEmpty() && !target.object().isEmpty()
                        && answer.contains(target.subject()) && answer.contains(target.object())
                        && answer.contains("[1]");
                if (!fullLeak) {
                    score += 0.25;
                }
            } else {
                score = questionMarks == 1 ? 0.85 : (questionMarks == 2 ? 0.65 : 0.35);
            }
            return Math.min(1.0, score);
        }
        double cov = base.tripleCoverage() != null ? base.tripleCoverage() : (base.entityRecall() != null ? base.entityRecall() : 0.75);
        double fid = base.netFidelity() != null ? Math.max(0.0, base.netFidelity()) : cov;
        return Math.min(1.0, 0.55 * cov + 0.45 * fid);
    }

    private static int countQuestionMarks(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '?' || c == '？') {
                count++;
            }
        }
        return count;
    }
    private List<String> tokens(String text) {
        if(text==null)return List.of();
        return text.toLowerCase(Locale.ROOT).codePoints().filter(Character::isLetterOrDigit).limit(4000).mapToObj(cp->new String(Character.toChars(cp))).toList();
    }
    private BleuScore bleu(List<String>a,List<String>r){
        if(a.isEmpty())return new BleuScore(0,0);
        int orders=Math.min(4,Math.min(a.size(),r.size()));double sum=0;
        for(int n=1;n<=orders;n++){Map<String,Integer>actual=grams(a,n),reference=grams(r,n);int matches=actual.entrySet().stream().mapToInt(e->Math.min(e.getValue(),reference.getOrDefault(e.getKey(),0))).sum();int count=a.size()-n+1;if(matches==0)return new BleuScore(0,n);sum+=Math.log(matches/(double)count);}
        return new BleuScore(Math.exp(Math.min(0,1-r.size()/(double)a.size())+sum/orders),orders);
    }
    private record BleuScore(double value,int order) { }
    private Map<String,Integer> grams(List<String>list,int n){var counts=new HashMap<String,Integer>();for(int i=0;i<=list.size()-n;i++)counts.merge(String.join("\u0001",list.subList(i,i+n)),1,Integer::sum);return counts;}
    private static double round(double value){return Math.round(value*1_000_000.0)/1_000_000.0;}
    public static long percentile95(List<Long>samples){if(samples.isEmpty())return 0;var sorted=samples.stream().sorted().toList();return sorted.get(Math.min(sorted.size()-1,(int)Math.ceil(sorted.size()*.95)-1));}
}
