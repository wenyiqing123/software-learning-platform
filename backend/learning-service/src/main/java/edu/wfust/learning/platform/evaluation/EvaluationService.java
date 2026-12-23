package edu.wfust.learning.platform.evaluation;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.mapper.EvaluationMapper;
import edu.wfust.learning.platform.entity.ExperimentAssignmentEntity;
import edu.wfust.learning.platform.mapper.ExperimentAssignmentMapper;
import edu.wfust.learning.platform.entity.AiExperimentEntity;
import edu.wfust.learning.platform.mapper.AiExperimentMapper;
import edu.wfust.learning.platform.experimenttask.ExperimentTaskService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class EvaluationService {
    private final EvaluationMapper mapper;
    private final ObjectMapper json;
    private final Clock clock;
    private final ExperimentAssignmentMapper assignments;
    private final AiExperimentMapper experimentMapper;
    private final ExperimentTaskService taskService;
    private final RedisCacheClient cacheClient;

    public EvaluationService(EvaluationMapper mapper,ObjectMapper json,Clock clock){this(mapper,json,clock,null,null,null,(RedisCacheClient)null);}
    public EvaluationService(EvaluationMapper mapper,ObjectMapper json,Clock clock,ExperimentAssignmentMapper assignments){this(mapper,json,clock,assignments,null,null,(RedisCacheClient)null);}
    public EvaluationService(EvaluationMapper mapper,ObjectMapper json,Clock clock,ExperimentAssignmentMapper assignments,AiExperimentMapper experimentMapper,ExperimentTaskService taskService){
        this(mapper,json,clock,assignments,experimentMapper,taskService,(RedisCacheClient)null);
    }
    EvaluationService(EvaluationMapper mapper,ObjectMapper json,Clock clock,ExperimentAssignmentMapper assignments,AiExperimentMapper experimentMapper,ExperimentTaskService taskService,RedisCacheClient cacheClient){
        this.mapper=mapper;
        this.json=json;
        this.clock=clock;
        this.assignments=assignments;
        this.experimentMapper=experimentMapper;
        this.taskService=taskService;
        this.cacheClient=cacheClient;
    }
    @org.springframework.beans.factory.annotation.Autowired
    public EvaluationService(EvaluationMapper mapper,ObjectMapper json,Clock clock,ExperimentAssignmentMapper assignments,AiExperimentMapper experimentMapper,ExperimentTaskService taskService,ObjectProvider<RedisCacheClient> cacheProvider){
        this(mapper,json,clock,assignments,experimentMapper,taskService,cacheProvider==null?null:cacheProvider.getIfAvailable());
    }

    @Transactional
    public SessionView start(long userId,StartRequest request){
        if(!request.consentAccepted()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"必须先阅读并同意评估说明");
        if(request.conditionKey()==null||request.conditionKey().isBlank()||request.taskKey()==null||request.taskKey().isBlank()||request.consentVersion()==null||request.consentVersion().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"评估条件、任务和同意版本不能为空");
        String finalTaskOrder = request.taskOrder() == null ? null : request.taskOrder().strip();
        if(request.assignmentId()!=null){
            if(assignments==null)
                throw new ResponseStatusException(HttpStatus.NOT_FOUND,"实验分配不存在或不属于当前用户");
            var assignment=assignments.selectById(request.assignmentId());
            if(assignment==null||!Long.valueOf(userId).equals(assignment.getUserId()))
                throw new ResponseStatusException(HttpStatus.NOT_FOUND,"实验分配不存在或不属于当前用户");
            var detail=assignments.findDetailForUser(request.assignmentId(),userId);
            if(detail==null)
                throw new ResponseStatusException(HttpStatus.NOT_FOUND,"实验分配不存在或不属于当前用户");
            if(!"OPEN".equalsIgnoreCase(detail.taskStatus()))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"实验任务当前未开放");
            if("COMPLETED".equalsIgnoreCase(detail.assignmentStatus()))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"实验任务分配已完成");
            String serverOrder=detail.taskOrder();
            if(serverOrder==null||(!"A→B".equals(serverOrder)&&!"B→A".equals(serverOrder)))
                throw new ResponseStatusException(HttpStatus.CONFLICT,"实验组未配置有效评估顺序");
            if(finalTaskOrder!=null&&!finalTaskOrder.isEmpty()&&!serverOrder.equals(finalTaskOrder))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"客户端指定的评估顺序与服务端权威顺序不匹配");
            finalTaskOrder=serverOrder;
        }
        var row=new EvaluationMapper.SessionRow(null,userId,request.conditionKey().strip(),request.taskKey().strip(),finalTaskOrder,request.assignmentId(),request.consentVersion().strip(),LocalDateTime.now(clock),null,null,null,null,null);
        mapper.insertSession(row);
        var saved=row.getId()!=null?mapper.findSession(userId,row.getId()):null;
        return view(saved!=null?saved:row);
    }

    public List<SessionView> mine(long userId){
        var sessions=mapper.listOwned(userId);
        var phases=mapper.listOwnedPhaseStatuses(userId);
        var phaseMap=phases==null?Map.<Long,List<String>>of():phases.stream()
                .collect(Collectors.groupingBy(EvaluationMapper.PhaseRow::sessionId,Collectors.mapping(EvaluationMapper.PhaseRow::phase,Collectors.toList())));
        return sessions.stream().map(s->{
            var cp=phaseMap.getOrDefault(s.getId(),List.of());
            return new SessionView(s.getId(),s.getConditionKey(),s.getTaskKey(),s.getTaskOrder(),s.getAssignmentId(),s.getConsentVersion(),s.getStartedAt(),s.getCompletedAt(),s.getElapsedSeconds(),s.getPsychologicalEffort(),s.getFeedback(),cp);
        }).toList();
    }

    @Transactional
    public void measure(long userId,long sessionId,MeasureRequest request){
        owned(userId,sessionId);
        if(!List.of("PRE","POST","DELAYED","EQUIVALENT").contains(request.phase())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"测量阶段必须是 PRE、POST、DELAYED 或 EQUIVALENT");
        if(request.score()<0||request.score()>100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"测验得分必须在0到100之间");
        mapper.upsertMeasurement(userId,sessionId,request.phase(),request.score(),write(request.responses()),LocalDateTime.now(clock));
    }

    @Transactional
    public SessionView complete(long userId,long sessionId,CompleteRequest request){
        var row=owned(userId,sessionId);
        if(row.getAssignmentId()!=null){
            if(!mapper.hasMeasurement(userId,sessionId,"PRE")){
                throw new ResponseStatusException(HttpStatus.CONFLICT,"完成实验任务评估前必须先完成前测 (PRE)");
            }
            if(!mapper.hasMeasurement(userId,sessionId,"POST")){
                throw new ResponseStatusException(HttpStatus.CONFLICT,"完成实验任务评估前必须先完成后测 (POST)");
            }
            if(!hasSuccessfulRun(userId,row.getAssignmentId())){
                throw new ResponseStatusException(HttpStatus.CONFLICT,"未找到该任务的已持久化成功实验运行记录");
            }
        }
        LocalDateTime serverStart;
        if(row.getAssignmentId()!=null){
            if(assignments==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"未配置实验分配依赖");
            var detail=assignments.findDetailForUser(row.getAssignmentId(),userId);
            if(detail!=null&&detail.startedAt()!=null){
                serverStart=detail.startedAt();
            } else {
                var entity=assignments.selectById(row.getAssignmentId());
                if(entity==null||!Long.valueOf(userId).equals(entity.getUserId())||entity.getStartedAt()==null){
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"实验分配缺少有效开始时间");
                }
                serverStart=entity.getStartedAt();
            }
        } else {
            serverStart=row.getStartedAt();
        }
        if(serverStart==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"评估会话缺少有效开始时间");
        LocalDateTime now=LocalDateTime.now(clock);
        long elapsed=java.time.Duration.between(serverStart,now).getSeconds();
        if(elapsed<1||elapsed>86400) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"任务用时必须在1秒到24小时之间");
        if(request.psychologicalEffort()<1||request.psychologicalEffort()>9) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"心理努力评分必须在1到9之间");
        validateCognitiveLoadScore(request.iclScore());
        validateCognitiveLoadScore(request.eclScore());
        validateCognitiveLoadScore(request.gclScore());
        String feedback=CognitiveLoadCodec.encode(request.iclScore(),request.eclScore(),request.gclScore(),request.feedback());
        if(feedback.length()>2000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"反馈不能超过2000字");
        mapper.complete(userId,sessionId,(int)elapsed,request.psychologicalEffort(),feedback,now);
        if(row.getAssignmentId()!=null&&taskService!=null){
            taskService.completeRun(userId,row.getAssignmentId(),true);
        }
        if(cacheClient!=null){
            cacheClient.runAfterCommit(()->cacheClient.delete(RedisKeys.learnerScaffoldSignal(userId)));
        }
        return view(mapper.findSession(userId,sessionId));
    }

    @Transactional
    public void abandon(long userId, long sessionId) {
        var row = owned(userId, sessionId);
        if (row.getCompletedAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已完成的评估会话不可放弃删除");
        }
        mapper.deleteMeasurements(userId, sessionId);
        mapper.deleteUncompletedSession(userId, sessionId);
    }

    public List<SummaryView> summary(String conditionKey){
        var details=mapper.completedRows(conditionKey);
        if(details!=null&&!details.isEmpty()){
            // 若查询单个条件且需要相对教学效率 E，仍在本结果集合内池化标准化；查询全量时自然跨条件池化
            List<EvaluationStatistics.Row> allRows=toStatRows(details);
            Map<String,List<EvaluationMapper.DetailRow>> byCondition=details.stream().collect(Collectors.groupingBy(EvaluationMapper.DetailRow::conditionKey, java.util.TreeMap::new, Collectors.toList()));
            return byCondition.entrySet().stream().map(entry -> {
                long feedback=entry.getValue().stream().filter(row -> Boolean.TRUE.equals(row.feedbackProvided())).count();
                var loads=entry.getValue().stream().map(row->CognitiveLoadCodec.parse(row.rawFeedback())).toList();
                Double meanIcl=meanNullable(loads.stream().map(CognitiveLoadCodec.CognitiveLoad3D::icl).toList());
                Double meanEcl=meanNullable(loads.stream().map(CognitiveLoadCodec.CognitiveLoad3D::ecl).toList());
                Double meanGcl=meanNullable(loads.stream().map(CognitiveLoadCodec.CognitiveLoad3D::gcl).toList());
                return toSummary(EvaluationStatistics.summarize(entry.getKey(),allRows),feedback,meanIcl,meanEcl,meanGcl);
            }).toList();
        }
        return mapper.summary(conditionKey).stream().map(row->new SummaryView(row.conditionKey(),row.sampleCount(),null,null,null,round(row.meanPreScore()),round(row.meanPostScore()),null,null,null,null,null,null,null,round(row.meanGain()),round(row.meanEffort()),null,null,null,round(row.meanElapsedSeconds()),null,null,null,row.feedbackCount(),null,null,null)).toList();
    }

    public EvaluationInferenceEngine.ComparisonReport compare(String conditionA, String conditionB){
        String a=conditionA==null?"":conditionA.strip();
        String b=conditionB==null?"":conditionB.strip();
        if(a.isEmpty()||b.isEmpty()){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"必须提供两个有效的对比条件标识");
        }
        if(a.equals(b)){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"两个对比条件标识不能相同");
        }
        var details=mapper.completedRows(null);
        return EvaluationInferenceEngine.compare(a,b,toStatRows(details==null?List.of():details));
    }

    public String exportAnonymized(String conditionKey){
        var details=mapper.completedRows(conditionKey);
        if(details==null) details=List.of();
        List<EvaluationStatistics.Row> statRows=toStatRows(details);
        List<EvaluationStatistics.EfficiencyPoint> points=EvaluationStatistics.computeEfficiencyPoints(statRows);
        StringBuilder csv=new StringBuilder("participantCode,conditionKey,taskKey,taskOrder,elapsedSeconds,psychologicalEffort,preScore,postScore,delayedScore,iclScore,eclScore,gclScore,zPerformance,zEffort,instructionalEfficiency,germaneLoadRatio\n");
        for(int i=0;i<details.size();i++){
            var row=details.get(i);
            var pt=points.get(i);
            var cl=CognitiveLoadCodec.parse(row.rawFeedback());
            csv.append(csvSafe(EvaluationStatistics.participantCode(row.userId()))).append(',')
                    .append(csvSafe(row.conditionKey())).append(',')
                    .append(csvSafe(row.taskKey())).append(',')
                    .append(csvSafe(row.taskOrder())).append(',')
                    .append(numValue(row.elapsedSeconds())).append(',')
                    .append(numValue(row.effort())).append(',')
                    .append(numValue(row.preScore())).append(',')
                    .append(numValue(row.postScore())).append(',')
                    .append(numValue(row.delayedScore())).append(',')
                    .append(numValue(cl.icl())).append(',')
                    .append(numValue(cl.ecl())).append(',')
                    .append(numValue(cl.gcl())).append(',')
                    .append(numValue(pt.zPerformance())).append(',')
                    .append(numValue(pt.zEffort())).append(',')
                    .append(numValue(pt.instructionalEfficiency())).append(',')
                    .append(numValue(pt.germaneLoadRatio())).append('\n');
        }
        return csv.toString();
    }

    private static List<EvaluationStatistics.Row> toStatRows(List<EvaluationMapper.DetailRow> details){
        return details.stream().map(row->{
            var cl=CognitiveLoadCodec.parse(row.rawFeedback());
            return new EvaluationStatistics.Row(row.userId(),row.conditionKey(),row.taskKey(),row.taskOrder(),row.elapsedSeconds(),row.effort(),row.preScore(),row.postScore(),row.delayedScore(),cl.icl(),cl.ecl(),cl.gcl());
        }).toList();
    }

    private EvaluationMapper.SessionRow owned(long userId,long id){var row=mapper.findSession(userId,id);if(row==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"评估会话不存在或不属于当前用户");return row;}
    private boolean ownsAssignment(long userId,long assignmentId){ExperimentAssignmentEntity assignment=assignments.selectById(assignmentId);return assignment!=null&&Long.valueOf(userId).equals(assignment.getUserId());}
    private SessionView view(EvaluationMapper.SessionRow row){return new SessionView(row.getId(),row.getConditionKey(),row.getTaskKey(),row.getTaskOrder(),row.getAssignmentId(),row.getConsentVersion(),row.getStartedAt(),row.getCompletedAt(),row.getElapsedSeconds(),row.getPsychologicalEffort(),row.getFeedback());}
    private SummaryView toSummary(EvaluationStatistics.Summary stats,long feedbackCount,Double meanIcl,Double meanEcl,Double meanGcl){
        return new SummaryView(
                stats.conditionKey(),(long)stats.sampleCount(),stats.medianPreScore(),stats.stddevPreScore(),stats.iqrPreScore(),stats.meanPreScore(),
                stats.meanPostScore(),stats.medianPostScore(),stats.stddevPostScore(),stats.iqrPostScore(),
                stats.meanDelayedScore(),stats.medianDelayedScore(),stats.stddevDelayedScore(),stats.iqrDelayedScore(),
                stats.meanGain(),stats.meanEffort(),stats.medianEffort(),stats.stddevEffort(),stats.iqrEffort(),
                stats.meanElapsedSeconds(),stats.medianElapsedSeconds(),stats.stddevElapsedSeconds(),stats.iqrElapsedSeconds(),
                feedbackCount,meanIcl,meanEcl,meanGcl,
                stats.meanInstructionalEfficiency(),stats.medianInstructionalEfficiency(),stats.meanZPerformance(),stats.meanZEffort(),
                stats.meanGermaneLoadRatio(),stats.orderABCount(),stats.orderBACount(),stats.orderBalanceStatus()
        );
    }
    private static void validateCognitiveLoadScore(Integer score){if(score!=null&&(score<1||score>7))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"三维主观认知负荷（ICL/ECL/GCL）评分必须在 1 到 7 之间");}
    private static Double meanNullable(List<Integer> values){var present=values.stream().filter(java.util.Objects::nonNull).toList();if(present.isEmpty())return null;return round(present.stream().mapToInt(Integer::intValue).average().orElse(0.0));}
    private String write(List<String> responses){try{return json.writeValueAsString(responses==null?List.of():responses);}catch(Exception e){throw new IllegalStateException("无法保存测量答案",e);}}
    private static Double round(Double value){return value==null||!Double.isFinite(value)?null:Math.round(value*100.0)/100.0;}
    private static String csvSafe(Object value){
        if(value==null)return "";
        String text=String.valueOf(value);
        if(!text.isEmpty()){
            char first=text.charAt(0);
            if(first=='='||first=='+'||first=='-'||first=='@'||first=='\t'||first=='\r'){
                text="'"+text;
            }
        }
        String escaped=text.replace("\"","\"\"");
        return escaped.contains(",")||escaped.contains("\n")||escaped.contains("\r")||escaped.contains("\"")?"\""+escaped+"\"":escaped;
    }
    private static String numValue(Number value){
        if(value==null)return "";
        if(value instanceof Double d&&!Double.isFinite(d))return "";
        if(value instanceof Float f&&!Float.isFinite(f))return "";
        return String.valueOf(value);
    }

    private boolean hasSuccessfulRun(long userId, long assignmentId) {
        if (experimentMapper == null) return false;
        var runs = experimentMapper.selectList(new QueryWrapper<AiExperimentEntity>()
                .eq("user_id", userId)
                .eq("assignment_id", assignmentId));
        if (runs == null || runs.isEmpty()) return false;
        for (var run : runs) {
            String jsonStr = run.getResultsJson();
            if (jsonStr == null || jsonStr.isBlank()) continue;
            try {
                List<Map<String, Object>> results = json.readValue(jsonStr, new TypeReference<List<Map<String, Object>>>() {});
                if (results != null && results.stream().anyMatch(r -> {
                    Object error = r.get("error");
                    return error == null || String.valueOf(error).isBlank();
                })) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    public record StartRequest(String conditionKey,String taskKey,String taskOrder,Long assignmentId,String consentVersion,boolean consentAccepted) { public StartRequest(String conditionKey,String taskKey,String consentVersion,boolean consentAccepted){this(conditionKey,taskKey,null,null,consentVersion,consentAccepted);} }
    public record MeasureRequest(String phase,double score,List<String> responses) { }
    public record CompleteRequest(int elapsedSeconds,int psychologicalEffort,String feedback,Integer iclScore,Integer eclScore,Integer gclScore) {
        public CompleteRequest(int elapsedSeconds,int psychologicalEffort,String feedback){
            this(elapsedSeconds,psychologicalEffort,feedback,null,null,null);
        }
    }
    public record SessionView(Long id,String conditionKey,String taskKey,String taskOrder,Long assignmentId,String consentVersion,LocalDateTime startedAt,LocalDateTime completedAt,Integer elapsedSeconds,Integer psychologicalEffort,String feedback,List<String> completedPhases) {
        public SessionView(Long id,String conditionKey,String taskKey,String taskOrder,Long assignmentId,String consentVersion,LocalDateTime startedAt,LocalDateTime completedAt,Integer elapsedSeconds,Integer psychologicalEffort,String feedback){
            this(id,conditionKey,taskKey,taskOrder,assignmentId,consentVersion,startedAt,completedAt,elapsedSeconds,psychologicalEffort,feedback,List.of());
        }
    }
    public record SummaryView(
            String conditionKey,Long sampleCount,Double medianPreScore,Double stddevPreScore,Double iqrPreScore,Double meanPreScore,
            Double meanPostScore,Double medianPostScore,Double stddevPostScore,Double iqrPostScore,
            Double meanDelayedScore,Double medianDelayedScore,Double stddevDelayedScore,Double iqrDelayedScore,
            Double meanGain,Double meanEffort,Double medianEffort,Double stddevEffort,Double iqrEffort,
            Double meanElapsedSeconds,Double medianElapsedSeconds,Double stddevElapsedSeconds,Double iqrElapsedSeconds,
            Long feedbackCount,Double meanIcl,Double meanEcl,Double meanGcl,
            Double meanInstructionalEfficiency,Double medianInstructionalEfficiency,Double meanZPerformance,Double meanZEffort,
            Double meanGermaneLoadRatio,Integer orderABCount,Integer orderBACount,String orderBalanceStatus
    ) {
        public SummaryView(String conditionKey,Long sampleCount,Double medianPreScore,Double stddevPreScore,Double iqrPreScore,Double meanPreScore,Double meanPostScore,Double medianPostScore,Double stddevPostScore,Double iqrPostScore,Double meanDelayedScore,Double medianDelayedScore,Double stddevDelayedScore,Double iqrDelayedScore,Double meanGain,Double meanEffort,Double medianEffort,Double stddevEffort,Double iqrEffort,Double meanElapsedSeconds,Double medianElapsedSeconds,Double stddevElapsedSeconds,Double iqrElapsedSeconds,Long feedbackCount,Double meanIcl,Double meanEcl,Double meanGcl){
            this(conditionKey,sampleCount,medianPreScore,stddevPreScore,iqrPreScore,meanPreScore,meanPostScore,medianPostScore,stddevPostScore,iqrPostScore,meanDelayedScore,medianDelayedScore,stddevDelayedScore,iqrDelayedScore,meanGain,meanEffort,medianEffort,stddevEffort,iqrEffort,meanElapsedSeconds,medianElapsedSeconds,stddevElapsedSeconds,iqrElapsedSeconds,feedbackCount,meanIcl,meanEcl,meanGcl,null,null,null,null,null,0,0,"UNASSIGNED");
        }
        public SummaryView(String conditionKey,Long sampleCount,Double medianPreScore,Double stddevPreScore,Double iqrPreScore,Double meanPreScore,Double meanPostScore,Double medianPostScore,Double stddevPostScore,Double iqrPostScore,Double meanDelayedScore,Double medianDelayedScore,Double stddevDelayedScore,Double iqrDelayedScore,Double meanGain,Double meanEffort,Double medianEffort,Double stddevEffort,Double iqrEffort,Double meanElapsedSeconds,Double medianElapsedSeconds,Double stddevElapsedSeconds,Double iqrElapsedSeconds,Long feedbackCount){
            this(conditionKey,sampleCount,medianPreScore,stddevPreScore,iqrPreScore,meanPreScore,meanPostScore,medianPostScore,stddevPostScore,iqrPostScore,meanDelayedScore,medianDelayedScore,stddevDelayedScore,iqrDelayedScore,meanGain,meanEffort,medianEffort,stddevEffort,iqrEffort,meanElapsedSeconds,medianElapsedSeconds,stddevElapsedSeconds,iqrElapsedSeconds,feedbackCount,null,null,null,null,null,null,null,null,0,0,"UNASSIGNED");
        }
    }
}
