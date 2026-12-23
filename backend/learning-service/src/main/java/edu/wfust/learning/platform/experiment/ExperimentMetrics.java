package edu.wfust.learning.platform.experiment;

import edu.wfust.learning.common.faithfulness.FaithfulnessModels;
import edu.wfust.learning.common.faithfulness.KnowledgeFaithfulnessAuditor;
import org.springframework.stereotype.Component;
import java.util.*;

/** Character-token metrics for Chinese course answers; reference-based plus deterministic symbolic faithfulness proxy. */
@Component
public class ExperimentMetrics {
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
            String faithfulnessRiskLevel
    ) {
        /** 兼容既有 5 参调用与历史单测 */
        public Scores(Double rougeL, Double bleu4, Integer bleuOrder, Double entityRecall, String tokenizer) {
            this(rougeL, bleu4, bleuOrder, entityRecall, tokenizer, null, null, null, null,
                    null, null, null, null, null, null);
        }

        /** 兼容既有 9 参调用与历史单测 */
        public Scores(Double rougeL, Double bleu4, Integer bleuOrder, Double entityRecall, String tokenizer,
                      Double km, Double eKm, Double rKm, Double entityOrderScore) {
            this(rougeL, bleu4, bleuOrder, entityRecall, tokenizer, km, eKm, rKm, entityOrderScore,
                    null, null, null, null, null, null);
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
                symbolicEntailment, contradictionRate, netFidelity, tripleCoverage, qualifierPreservation, faithfulnessRiskLevel);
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
