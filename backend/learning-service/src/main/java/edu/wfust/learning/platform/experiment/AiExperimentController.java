package edu.wfust.learning.platform.experiment;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels;
import edu.wfust.learning.platform.entity.AiExperimentEntity;
import edu.wfust.learning.platform.mapper.AiExperimentMapper;
import edu.wfust.learning.platform.experimenttask.ExperimentTaskService;
import edu.wfust.learning.platform.experimenttask.ExperimentTaskTypeCodec;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@RestController @RequestMapping("/api/experiments")
public class AiExperimentController {
    private final AiExperimentMapper mapper;
    private final ObjectMapper json;
    private final AiComparisonClient ai;
    private final ExperimentMetrics metrics;
    private final ExperimentTaskService taskService;
    private final ExperimentExport exporter;
    public AiExperimentController(AiExperimentMapper mapper,ObjectMapper json,AiComparisonClient ai,ExperimentMetrics metrics,ExperimentTaskService taskService,ExperimentExport exporter){this.mapper=mapper;this.json=json;this.ai=ai;this.metrics=metrics;this.taskService=taskService;this.exporter=exporter;}
    public record RunRequest(@Size(max=2000)String question,Boolean includeAblations,@Size(max=4000)String referenceAnswer,@Size(max=40)List<@NotBlank @Size(max=100)String> expectedEntities,String experimentType,Long taskId){
        public RunRequest {
            if(includeAblations==null) includeAblations=false;
            if(experimentType==null || experimentType.isBlank()) experimentType="METHODS";
        }
    }
    public record RatingRequest(@NotEmpty @Size(max=8)Map<@NotBlank String,@Min(1)@Max(5)Integer> ratings){}
    public record ExperimentView(String id,String question,String createdAt,List<Map<String,Object>> results,Map<String,Integer> ratings,Map<String,Object> evaluation,Long taskId,Long assignmentId){}
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping public List<ExperimentView> list(Authentication auth){return mapper.selectList(new QueryWrapper<AiExperimentEntity>().eq("user_id",userId(auth)).orderByDesc("created_at").last("LIMIT 100")).stream().map(this::view).toList();}
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(value="/export",produces="text/csv;charset=UTF-8") public String exportCsv(Authentication auth){return ExperimentExport.csv(exporter.rows(list(auth)));}
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(value="/export/json",produces="application/json") public Map<String,Object> exportJson(Authentication auth){return Map.of("schemaVersion","experiment-export-v2","exportedAt",LocalDateTime.now().toString(),"runs",exporter.rows(list(auth)));}

    @PostMapping("/run") @ResponseStatus(HttpStatus.CREATED)
    public ExperimentView run(Authentication auth,@RequestHeader("Authorization")String authorization,@Valid @RequestBody RunRequest request){
        boolean isAdmin=auth.getAuthorities().stream().anyMatch(a->a.getAuthority().equals("ROLE_ADMIN"));
        Long assignmentId=null;
        String question;
        String experimentType;
        boolean includeAblations;
        String referenceAnswer;
        List<String> expectedEntities;
        Long taskId=request.taskId();
        String assignedConditionKey=null;

        if(isAdmin){
            if(request.question()==null||request.question().isBlank()){
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"实验题目不能为空");
            }
            experimentType=request.experimentType();
            if(experimentType==null||experimentType.isBlank()) experimentType="METHODS";
            if(!Set.of("METHODS","QWEN_MATRIX","KG_LITERATURE","PEDAGOGICAL_STRATEGY").contains(experimentType)){
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"实验类型无效");
            }
            if(experimentType.equals("QWEN_MATRIX")&&Boolean.TRUE.equals(request.includeAblations())){
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Qwen 2×3 矩阵实验不包含既有方法消融条件");
            }
            if(experimentType.equals("KG_LITERATURE")&&Boolean.TRUE.equals(request.includeAblations())){
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"文献四臂消融实验不包含既有方法消融条件");
            }
            if(experimentType.equals("PEDAGOGICAL_STRATEGY")&&Boolean.TRUE.equals(request.includeAblations())){
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"追问与解释教学策略实验不包含既有方法消融条件");
            }
            question=request.question().strip();
            includeAblations=Boolean.TRUE.equals(request.includeAblations());
            referenceAnswer=request.referenceAnswer()==null?"":request.referenceAnswer().strip();
            expectedEntities=request.expectedEntities()==null?List.of():request.expectedEntities();
            if(taskId!=null) assignmentId=taskService.bindRun(userId(auth),taskId);
        }else{
            if(taskId==null){
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"学生运行实验必须指定任务 ID");
            }
            var spec=taskService.getAssignedRunSpec(userId(auth),taskId);
            assignmentId=taskService.bindRun(userId(auth),taskId);
            question=spec.question().strip();
            experimentType=spec.experimentType();
            includeAblations=spec.includeAblations();
            referenceAnswer=spec.referenceAnswer()==null?"":spec.referenceAnswer().strip();
            expectedEntities=spec.expectedEntities()==null?List.of():spec.expectedEntities();
            assignedConditionKey=spec.assignedConditionKey();
            if("PEDAGOGICAL_STRATEGY".equals(experimentType)
                    && !ExperimentTaskTypeCodec.isValidPedagogicalArmCondition(assignedConditionKey)){
                throw new ResponseStatusException(HttpStatus.CONFLICT,"当前实验组条件标识未绑定有效的教学策略实验臂");
            }
        }

        var results=switch(experimentType){
            case "QWEN_MATRIX" -> ai.compareQwenMatrix(question,authorization);
            case "KG_LITERATURE" -> ai.compareLiterature(question,authorization);
            case "PEDAGOGICAL_STRATEGY" -> ai.comparePedagogicalStrategy(question,authorization);
            default -> ai.compare(question,includeAblations,authorization);
        };
        results=sanitizeResults(results);
        // 真人受控教学策略实验被试盲法隔离（Fail-Closed）：学生端仅保留所属实验组单臂结果，匹配为空时直接 409 拒绝，严防回退暴露全部三臂答案
        if(!isAdmin && "PEDAGOGICAL_STRATEGY".equals(experimentType)){
            String targetCond=assignedConditionKey==null?"":assignedConditionKey.strip();
            List<Map<String,Object>> blinded=results.stream()
                    .filter(r->targetCond.equalsIgnoreCase(String.valueOf(r.getOrDefault("resultKey",""))))
                    .toList();
            if(blinded.isEmpty()){
                throw new ResponseStatusException(HttpStatus.CONFLICT,"当前实验组条件标识未绑定有效的教学策略实验臂");
            }
            results=blinded;
        }
        var perMode=new LinkedHashMap<String,Object>();
        for(var result:results){
            String mode=String.valueOf(result.getOrDefault("resultKey",result.get("mode")));
            Object error=result.get("error");
            if(error==null||String.valueOf(error).isBlank()){
                List<FaithfulnessModels.EvidenceTripleInput> evidenceTriples=extractEvidenceTriples(result.get("triples"));
                String ans=String.valueOf(result.getOrDefault("answer",""));
                if("PEDAGOGICAL_STRATEGY".equals(experimentType)){
                    String variant=String.valueOf(result.getOrDefault("modelVariant",""));
                    perMode.put(mode,metrics.evaluatePedagogicalStrategy(question,ans,mode,variant,referenceAnswer,expectedEntities,evidenceTriples));
                }else{
                    perMode.put(mode,metrics.evaluate(question,ans,referenceAnswer,expectedEntities,evidenceTriples));
                }
            }
        }
        var evaluation=new LinkedHashMap<String,Object>();
        evaluation.put("source","SERVER_AI_SERVICE");
        evaluation.put("experimentType",experimentType);
        evaluation.put("referenceAnswer",referenceAnswer);
        evaluation.put("expectedEntities",expectedEntities);
        evaluation.put("metricsByMode",perMode);
        evaluation.put("note",switch(experimentType){
            case "QWEN_MATRIX" -> "Qwen 基座与 LoRA × DIRECT/TRIPLES/RANKED；实体召回率、中文字符级 ROUGE-L/BLEU 与人工评分用于同题配对比较。未审校训练标签的结果属于探索性证据。";
            case "KG_LITERATURE" -> "文献四臂消融：DIRECT / 平铺三元组 / KGCDP-T 分组拓扑 / 双源原文融合；评测包含中文字符级 ROUGE-L、BLEU、KM/eKM/rKM 与实体提及顺序一致性（Order）。";
            case "PEDAGOGICAL_STRATEGY" -> "追问—解释策略三臂对照：固定直接解释 / 固定持续追问 / 理解证据与交互负荷自适应；联合评测策略适配度、遗漏联系聚焦度、符号忠实度（规则代理）与预估收敛轮次开销。";
            default -> "中文字符级 ROUGE-L / BLEU（最高4阶，有效阶数）；实体指标为期望实体召回率；参考答案与人工评分由评测者提供。";
        });

        var entity=new AiExperimentEntity();
        entity.setUserId(userId(auth));
        entity.setTaskId(taskId);
        entity.setAssignmentId(assignmentId);
        entity.setQuestion(question);
        entity.setResultsJson(json.writeValueAsString(results));
        entity.setRatingsJson("{}");
        entity.setEvaluationJson(json.writeValueAsString(evaluation));
        mapper.insert(entity);

        var view=view(mapper.selectById(entity.getId()));
        if(!isAdmin){
            var studentEval=new LinkedHashMap<>(view.evaluation());
            studentEval.remove("referenceAnswer");
            studentEval.remove("expectedEntities");
            view=new ExperimentView(
                    view.id(),
                    view.question(),
                    view.createdAt(),
                    view.results(),
                    view.ratings(),
                    studentEval,
                    view.taskId(),
                    view.assignmentId()
            );
        }
        return view;
    }
    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping("/{id}/ratings") @Transactional
    public ExperimentView rate(Authentication auth,@PathVariable Long id,@Valid @RequestBody RatingRequest request){
        long userId=userId(auth);var entity=mapper.selectOne(new QueryWrapper<AiExperimentEntity>().eq("id",id).eq("user_id",userId));
        if(entity==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"实验记录不存在");
        var existing=view(entity);var allowed=existing.results().stream().filter(r->r.get("error")==null||String.valueOf(r.get("error")).isBlank()).map(r->String.valueOf(r.getOrDefault("resultKey",r.get("mode")))).collect(Collectors.toSet());
        if(!allowed.containsAll(request.ratings().keySet()))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"只能为本次成功返回的模式评分");
        var ratings=new HashMap<>(existing.ratings());ratings.putAll(request.ratings());entity.setRatingsJson(json.writeValueAsString(ratings));mapper.update(null,new UpdateWrapper<AiExperimentEntity>().eq("id",id).eq("user_id",userId).set("ratings_json",entity.getRatingsJson()));return view(entity);
    }
    private long userId(Authentication auth){return Long.parseLong(auth.getName());}
    static List<Map<String,Object>> sanitizeResults(List<Map<String,Object>> results){
        return results.stream().map(AiExperimentController::sanitizeResult).toList();
    }
    private static Map<String,Object> sanitizeResult(Map<String,Object> raw){
        var result=new LinkedHashMap<>(raw);
        if(isRankedVariant(result)){
            result.remove("prompt");
            result.remove("systemPrompt");
            result.remove("systemPromptBody");
            result.remove("fixedSystemPrompt");
        }
        result.entrySet().removeIf(entry -> {
            String key=entry.getKey().toLowerCase(Locale.ROOT);
            return key.equals("systemprompttext") || key.equals("fixedsystempromptbody");
        });
        return result;
    }
    private static boolean isRankedVariant(Map<String,Object> result){
        for(String field:List.of("mode","resultKey")){
            Object val=result.get(field);
            if(val!=null){
                String upper=String.valueOf(val).trim().toUpperCase(Locale.ROOT);
                if("RANKED".equals(upper)||upper.endsWith("_RANKED")){
                    return true;
                }
            }
        }
        return false;
    }
    private static List<FaithfulnessModels.EvidenceTripleInput> extractEvidenceTriples(Object rawTriples){
        if(!(rawTriples instanceof List<?> list)||list.isEmpty()){
            return List.of();
        }
        List<FaithfulnessModels.EvidenceTripleInput> out=new ArrayList<>();
        int idx=1;
        for(Object item:list){
            if(!(item instanceof Map<?,?> map)){
                continue;
            }
            String subject=textOrEmpty(map.get("subject"));
            String predicate=textOrEmpty(map.get("predicate"));
            String object=textOrEmpty(map.get("object"));
            String quote="";
            List<FaithfulnessModels.QualifierInput> qualifiers=new ArrayList<>();
            Object provObj=map.get("provenance");
            if(provObj instanceof Map<?,?> prov){
                quote=textOrEmpty(prov.get("evidenceQuote"));
                Object qualsObj=prov.get("qualifiers");
                if(qualsObj instanceof List<?> qualList){
                    for(Object qItem:qualList){
                        if(qItem instanceof Map<?,?> qMap){
                            String qKind=textOrEmpty(qMap.get("kind"));
                            String qText=textOrEmpty(qMap.get("text"));
                            if(!qText.isEmpty()){
                                qualifiers.add(new FaithfulnessModels.QualifierInput(qKind,qText));
                            }
                        }
                    }
                }
            }
            if(!subject.isEmpty()||!object.isEmpty()){
                out.add(new FaithfulnessModels.EvidenceTripleInput(idx,subject,predicate,object,quote,qualifiers));
            }
            idx++;
        }
        return out;
    }
    private static String textOrEmpty(Object val){return val==null?"":String.valueOf(val).strip();}
    private ExperimentView view(AiExperimentEntity entity){return new ExperimentView(entity.getId().toString(),entity.getQuestion(),entity.getCreatedAt()==null?LocalDateTime.now().toString():entity.getCreatedAt().toString(),sanitizeResults(json.readValue(entity.getResultsJson(),new TypeReference<>(){})),json.readValue(entity.getRatingsJson(),new TypeReference<>(){}),entity.getEvaluationJson()==null?Map.of("source","LEGACY_BROWSER_IMPORT"):json.readValue(entity.getEvaluationJson(),new TypeReference<>(){}),entity.getTaskId(),entity.getAssignmentId());}
}
