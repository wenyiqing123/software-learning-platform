package edu.wfust.learning.platform.recommendation;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.*;
import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class RecommendationService {
    private static final Duration CACHE_TTL = Duration.ofMinutes(5);

    private final KnowledgePointMapper points;
    private final KnowledgeMasteryMapper masteryMapper;
    private final WrongQuestionMapper wrongMapper;
    private final ObjectMapper json;
    private final RecommendationSnapshotMapper snapshots;
    private final Clock clock;
    private final RedisCacheClient cache;
    private final TransactionTemplate txTemplate;
    private final CognitiveDiagnosisMapper diagnosisMapper;
    private final MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();

    public RecommendationService(KnowledgePointMapper points, KnowledgeMasteryMapper masteryMapper,
                                 WrongQuestionMapper wrongMapper, StringRedisTemplate redis, ObjectMapper json,
                                 RecommendationSnapshotMapper snapshots) {
        this(points, masteryMapper, wrongMapper, redis, json, snapshots, MasteryRetentionPolicy.DEFAULT_CLOCK, null);
    }

    public RecommendationService(KnowledgePointMapper points, KnowledgeMasteryMapper masteryMapper,
                                 WrongQuestionMapper wrongMapper, StringRedisTemplate redis, ObjectMapper json,
                                 RecommendationSnapshotMapper snapshots, Clock clock) {
        this(points, masteryMapper, wrongMapper, redis, json, snapshots, clock, null);
    }

    public RecommendationService(KnowledgePointMapper points, KnowledgeMasteryMapper masteryMapper,
                                 WrongQuestionMapper wrongMapper, StringRedisTemplate redis, ObjectMapper json,
                                 RecommendationSnapshotMapper snapshots, Clock clock,
                                 CognitiveDiagnosisMapper diagnosisMapper) {
        this.points = points;
        this.masteryMapper = masteryMapper;
        this.wrongMapper = wrongMapper;
        this.json = json;
        this.snapshots = snapshots;
        this.clock = clock == null ? MasteryRetentionPolicy.DEFAULT_CLOCK : clock;
        this.cache = new RedisCacheClient(redis, json, true);
        this.txTemplate = null;
        this.diagnosisMapper = diagnosisMapper;
    }

    @Autowired
    public RecommendationService(KnowledgePointMapper points, KnowledgeMasteryMapper masteryMapper,
                                 WrongQuestionMapper wrongMapper,
                                 ObjectMapper json,
                                 RecommendationSnapshotMapper snapshots,
                                 ObjectProvider<Clock> clockProvider,
                                 ObjectProvider<RedisCacheClient> cacheProvider,
                                 ObjectProvider<StringRedisTemplate> redisProvider,
                                 ObjectProvider<TransactionTemplate> txProvider,
                                 ObjectProvider<CognitiveDiagnosisMapper> diagnosisMapperProvider) {
        this.points = points;
        this.masteryMapper = masteryMapper;
        this.wrongMapper = wrongMapper;
        this.json = json;
        this.snapshots = snapshots;
        Clock providedClock = clockProvider == null ? null : clockProvider.getIfAvailable();
        this.clock = providedClock == null ? MasteryRetentionPolicy.DEFAULT_CLOCK : providedClock;
        RedisCacheClient providedCache = cacheProvider == null ? null : cacheProvider.getIfAvailable();
        this.cache = providedCache != null
                ? providedCache
                : new RedisCacheClient(redisProvider == null ? null : redisProvider.getIfAvailable(), json, true);
        this.txTemplate = txProvider == null ? null : txProvider.getIfAvailable();
        this.diagnosisMapper = diagnosisMapperProvider == null ? null : diagnosisMapperProvider.getIfAvailable();
    }

    public List<Recommendation> forUser(long userId) {
        String catalogVer = cache.currentVersion(RedisKeys.catalogVersion());
        String key = RedisKeys.recommendation(userId, catalogVer);
        // 先读取 Redis 缓存再决定是否开启数据库事务，避免缓存命中时占用数据库连接
        Optional<List<Recommendation>> cached = cache.get(key, new TypeReference<>() { });
        if (cached.isPresent()) {
            return cached.get();
        }

        List<Recommendation> result = computeRecommendations(userId);
        persistSnapshot(userId, result);
        cache.set(key, result, CACHE_TTL);
        return result;
    }

    private void persistSnapshot(long userId, List<Recommendation> result) {
        Runnable saveAction = () -> {
            snapshots.deleteForUser(userId);
            result.forEach(r -> snapshots.save(userId, r.id(), r.score(), r.reason()));
        };
        if (txTemplate != null) {
            txTemplate.executeWithoutResult(status -> saveAction.run());
        } else {
            saveAction.run();
        }
    }

    private List<Recommendation> computeRecommendations(long userId) {
        Map<Long,KnowledgeMasteryEntity> mastery=masteryMapper.selectList(new QueryWrapper<KnowledgeMasteryEntity>().eq("user_id",userId)).stream().collect(Collectors.toMap(KnowledgeMasteryEntity::getKnowledgePointId,m->m));
        Map<Long,MasteryRetentionPolicy.RetentionSnapshot> retentionByPoint=new HashMap<>();
        mastery.forEach((pointId,row)->retentionByPoint.put(pointId,retentionPolicy.evaluate(row,clock)));
        Map<Long,Integer> errors=new HashMap<>();
        wrongMapper.countByKnowledgePoint(userId).forEach(row->{Number id=(Number)row.get("knowledgePointId");if(id!=null)errors.put(id.longValue(),((Number)row.get("wrongCount")).intValue());});
        var all=points.selectList(new QueryWrapper<KnowledgePointEntity>().eq("enabled",true).inSql("course_id", "SELECT id FROM course WHERE enabled = 1").orderByAsc("sort_order").orderByAsc("id"));
        Map<Long,KnowledgePointEntity> byId=all.stream().collect(Collectors.toMap(KnowledgePointEntity::getId,p->p));
        Map<Long,List<Long>> blockers=new HashMap<>();var prerequisiteFor=new HashMap<Long,List<String>>();
        Map<Long,Integer> outDegree=new HashMap<>();
        for(var p:all){
            List<Long> prereqs=prerequisites(p).stream().filter(byId::containsKey).toList();
            for(Long pid:prereqs){
                outDegree.merge(pid,1,Integer::sum);
            }
            var missing=prereqs.stream().filter(id->unlockMastery(retentionByPoint.get(id))<60).toList();
            blockers.put(p.getId(),missing);
            for(Long id:missing)prerequisiteFor.computeIfAbsent(id,k->new ArrayList<>()).add(p.getName());
        }
        int maxOutDegree=outDegree.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        Map<Long, Double> effectiveMasteryMap = new HashMap<>();
        List<CrossCourseTransferAnalyzer.ConceptProfile> conceptProfiles = new ArrayList<>(all.size());
        for (var pt : all) {
            if (pt == null || pt.getId() == null) continue;
            var snapPt = retentionByPoint.getOrDefault(pt.getId(), MasteryRetentionPolicy.RetentionSnapshot.EMPTY);
            effectiveMasteryMap.put(pt.getId(), snapPt.effectiveMastery());
            conceptProfiles.add(new CrossCourseTransferAnalyzer.ConceptProfile(
                    pt.getId(), pt.getCourseId(), pt.getName(), pt.getGraphEntity()));
        }
        Map<Long,CognitiveDiagnosisMapper.SectionResourceRow> resourcesByPoint=new HashMap<>();
        if(diagnosisMapper!=null){
            List<CognitiveDiagnosisMapper.SectionResourceRow> rows=diagnosisMapper.sectionResourcesByUser(userId);
            if(rows!=null){
                for(var row:rows){
                    if(row!=null&&row.knowledgePointId()!=null){
                        resourcesByPoint.putIfAbsent(row.knowledgePointId(),row);
                    }
                }
            }
        }
        var result=all.stream().map(p->{
            var m=mastery.get(p.getId());
            MasteryRetentionPolicy.RetentionSnapshot snap=m==null?MasteryRetentionPolicy.RetentionSnapshot.EMPTY:retentionByPoint.getOrDefault(p.getId(),MasteryRetentionPolicy.RetentionSnapshot.EMPTY);
            double learned=m==null?0.0:snap.effectiveMastery();
            double peak=m==null?0.0:snap.peakMastery();
            long days=m==null?0L:snap.daysSinceLastPractice();
            String urgency=m==null?MasteryRetentionPolicy.ReviewUrgency.FRESH.name():snap.reviewUrgency().name();
            int wrong=errors.getOrDefault(p.getId(),0);
            int attempts=m==null?0:Optional.ofNullable(m.getAttemptCount()).orElse(0);
            double recency=m==null||m.getLastStudiedAt()==null?70:Math.min(100,Math.max(0,days*12.0));
            double repetition=m==null?50:Math.min(100,35+attempts*5.0);
            double sequence=100.0/(1+Math.max(0,Optional.ofNullable(p.getSortOrder()).orElse(1)-1));
            double decayBoost="DUE".equals(urgency)?12.0:"FADING".equals(urgency)?6.0:0.0;
            double score=(100-learned)*.45+Math.min(100,wrong*20.0)*.25+recency*.15+repetition*.10+sequence*.05+decayBoost;
            String kind=m==null?"入门":"DUE".equals(urgency)?"遗忘预警":"巩固";
            String reason;
            if("DUE".equals(urgency)){
                reason=(wrong>0?"关联未掌握错题累计 "+wrong+" 次，且":"")
                        +"距上次练习已 "+days+" 天，当前记忆保持估值回落至 "+Math.round(learned)+"%（历史峰值 "+Math.round(peak)+"%），建议优先复习。";
            }else if("FADING".equals(urgency)){
                reason=(wrong>0?"关联未掌握错题累计 "+wrong+" 次，且":"")
                        +"距上次练习已 "+days+" 天，当前记忆保持估值回落至 "+Math.round(learned)+"%，建议优先复习巩固。";
            }else{
                reason=wrong>0?"关联未掌握错题累计 "+wrong+" 次，建议结合图谱复习。":m==null?"尚无答题记录，按课程顺序建立基础。":"掌握度 "+Math.round(learned)+"%，结合近期练习安排复习。";
            }
            var missing=blockers.getOrDefault(p.getId(),List.of());
            if(missing.isEmpty()&&maxOutDegree>0&&outDegree.getOrDefault(p.getId(),0)>0){
                score+=8.0*outDegree.get(p.getId())/(double)maxOutDegree;
            }
            if(!missing.isEmpty()){score*=.35;kind="前置待补";reason="建议先学习前置知识："+missing.stream().map(id->byId.get(id).getName()).collect(Collectors.joining("、"))+"。";}
            else if(prerequisiteFor.containsKey(p.getId())){
                score=Math.max(score,85+(100-learned)*.1);kind="补齐基础";
                if("DUE".equals(urgency)||"FADING".equals(urgency)){
                    reason="作为 "+String.join("、",prerequisiteFor.get(p.getId()))+" 的前置知识，距上次练习已 "+days+" 天，当前记忆保持估值回落至 "+Math.round(learned)+"%，建议优先复习。";
                }else{
                    reason="作为 "+String.join("、",prerequisiteFor.get(p.getId()))+" 的前置知识，当前掌握度 "+Math.round(learned)+"%，优先补齐。";
                }
            }
            // 基于确定性多维阈值与先修拓扑分层（非黑盒模型）
            String srlQuadrant;
            if(!missing.isEmpty()||(m==null&&attempts==0)){
                srlQuadrant="FOUNDATION_NEEDED";
            }else if(learned<40.0&&wrong>=2){
                srlQuadrant="HIGH_FRICTION_STRUGGLE";
            }else if(learned>=75.0&&wrong==0){
                srlQuadrant="HIGH_FLUENCY";
            }else{
                srlQuadrant="STEADY_BUILDING";
            }
            var res=resourcesByPoint.get(p.getId());
            boolean sectionExists=res!=null&&res.sectionId()!=null;
            boolean sectionCompleted=res!=null&&Boolean.TRUE.equals(res.sectionCompleted());
            Long resolvedCourseId=p.getCourseId();
            Long resolvedSectionId=res==null?null:res.sectionId();
            String autonomyLevel;
            String autonomyLabel;
            String primaryActionType;
            String primaryActionLabel;
            String primaryRoute;
            boolean isRed=!missing.isEmpty()
                    ||(attempts==0&&sectionExists&&!sectionCompleted)
                    ||(learned<40.0&&wrong>=2&&sectionExists&&!sectionCompleted);
            if(isRed){
                autonomyLevel="RED";
                autonomyLabel="必修筑基";
                if(!missing.isEmpty()){
                    Long prereqId=missing.getFirst();
                    var prereqPt=byId.get(prereqId);
                    var preRes=resourcesByPoint.get(prereqId);
                    Long prereqCourseId=prereqPt==null?null:prereqPt.getCourseId();
                    if(preRes!=null&&preRes.microLessonId()!=null){
                        primaryActionType="MICRO_LESSON";
                        primaryActionLabel="先学前置微课";
                        primaryRoute=buildCourseSectionRoute("/micro-lessons",prereqCourseId,preRes.sectionId());
                        resolvedSectionId=preRes.sectionId();
                    }else if(preRes!=null&&preRes.sectionId()!=null){
                        primaryActionType="READING";
                        primaryActionLabel="先读前置小节";
                        primaryRoute=buildCourseSectionRoute("/courses",prereqCourseId,preRes.sectionId());
                        resolvedSectionId=preRes.sectionId();
                    }else{
                        primaryActionType="PRACTICE";
                        primaryActionLabel="补齐前置练习";
                        primaryRoute="/practice?knowledgePointId="+prereqId;
                    }
                }else if(res.microLessonId()!=null){
                    primaryActionType="MICRO_LESSON";
                    primaryActionLabel="先学证据微课";
                    primaryRoute=buildCourseSectionRoute("/micro-lessons",resolvedCourseId,res.sectionId());
                }else{
                    primaryActionType="READING";
                    primaryActionLabel="先精读课程小节";
                    primaryRoute=buildCourseSectionRoute("/courses",resolvedCourseId,res.sectionId());
                }
            }else if(learned>=75.0&&"FRESH".equals(urgency)&&wrong==0){
                autonomyLevel="GREEN";
                autonomyLabel="稳固进阶";
                primaryActionType="PRACTICE";
                primaryActionLabel="进阶拓展练习";
                primaryRoute="/practice?knowledgePointId="+p.getId();
            }else{
                autonomyLevel="YELLOW";
                autonomyLabel="自主调节";
                if("DUE".equals(urgency)||"FADING".equals(urgency)){
                    primaryActionType="REVIEW";
                    if(wrong>0){
                        primaryActionLabel="优先间隔复习";
                        primaryRoute="/review";
                    }else{
                        primaryActionLabel="闪卡巩固复习";
                        primaryRoute=resolvedCourseId!=null?"/flashcards?courseId="+resolvedCourseId:"/flashcards";
                    }
                }else{
                    primaryActionType="PRACTICE";
                    primaryActionLabel="靶向专项练习";
                    primaryRoute="/practice?knowledgePointId="+p.getId();
                }
            }
            CrossCourseTransferAnalyzer.TransferPrior transferPrior = CrossCourseTransferAnalyzer.analyze(
                    new CrossCourseTransferAnalyzer.ConceptProfile(p.getId(), p.getCourseId(), p.getName(), p.getGraphEntity()),
                    conceptProfiles,
                    effectiveMasteryMap
            );
            return new Recommendation(p.getId(),p.getName(),p.getGraphEntity(),kind,Math.round(Math.min(100,Math.max(0,score))*100)/100.0,reason,peak,learned,days,urgency,
                    autonomyLevel,autonomyLabel,srlQuadrant,primaryActionType,primaryActionLabel,primaryRoute,resolvedCourseId,resolvedSectionId,
                    transferPrior);
        }).sorted(Comparator.comparingDouble(Recommendation::score).reversed().thenComparing(Recommendation::id)).limit(12).toList();
        return result;
    }
    private static String buildCourseSectionRoute(String basePath,Long courseId,Long sectionId){
        if(courseId!=null&&sectionId!=null){
            return basePath+"?courseId="+courseId+"&sectionId="+sectionId;
        }
        if(courseId!=null){
            return basePath+"?courseId="+courseId;
        }
        if(sectionId!=null){
            return basePath+"?sectionId="+sectionId;
        }
        return basePath;
    }
    private List<Long> prerequisites(KnowledgePointEntity point){try{return point.getPrerequisitesJson()==null?List.of():json.readValue(point.getPrerequisitesJson(),new TypeReference<>(){});}catch(RuntimeException invalid){return List.of();}}
    private double unlockMastery(MasteryRetentionPolicy.RetentionSnapshot snapshot){return snapshot==null?0:Math.max(snapshot.peakMastery(),snapshot.currentMastery());}
    public record Recommendation(
            Long id,String title,String knowledgePoint,String kind,double score,String reason,
            Double peakMastery,Double effectiveMastery,Long daysSinceLastPractice,String reviewUrgency,
            String autonomyLevel,String autonomyLabel,String srlQuadrant,
            String primaryActionType,String primaryActionLabel,String primaryRoute,
            Long courseId,Long sectionId,
            CrossCourseTransferAnalyzer.TransferPrior transferPrior
    ){
        public Recommendation(
                Long id,String title,String knowledgePoint,String kind,double score,String reason,
                Double peakMastery,Double effectiveMastery,Long daysSinceLastPractice,String reviewUrgency,
                String autonomyLevel,String autonomyLabel,String srlQuadrant,
                String primaryActionType,String primaryActionLabel,String primaryRoute,
                Long courseId,Long sectionId
        ){
            this(id,title,knowledgePoint,kind,score,reason,peakMastery,effectiveMastery,daysSinceLastPractice,reviewUrgency,
                    autonomyLevel,autonomyLabel,srlQuadrant,primaryActionType,primaryActionLabel,primaryRoute,courseId,sectionId,null);
        }
        public Recommendation(Long id,String title,String knowledgePoint,String kind,double score,String reason){
            this(id,title,knowledgePoint,kind,score,reason,null,null,null,null,
                    null,null,null,null,null,null,null,null,null);
        }
        public Recommendation(Long id,String title,String knowledgePoint,String kind,double score,String reason,
                              Double peakMastery,Double effectiveMastery,Long daysSinceLastPractice,String reviewUrgency){
            this(id,title,knowledgePoint,kind,score,reason,peakMastery,effectiveMastery,daysSinceLastPractice,reviewUrgency,
                    null,null,null,null,null,null,null,null,null);
        }
    }
}
