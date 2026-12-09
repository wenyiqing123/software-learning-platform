package edu.wfust.learning.platform.practice;

import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.AdaptivePracticeMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

@Service
public class AdaptivePracticeService {
    private final AdaptivePracticeMapper mapper;
    private final ObjectMapper json;
    private final Clock clock;
    private final MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();

    public AdaptivePracticeService(AdaptivePracticeMapper mapper, ObjectMapper json) {
        this(mapper, json, MasteryRetentionPolicy.DEFAULT_CLOCK);
    }

    AdaptivePracticeService(AdaptivePracticeMapper mapper, ObjectMapper json, Clock clock) {
        this.mapper = mapper;
        this.json = json;
        this.clock = clock == null ? MasteryRetentionPolicy.DEFAULT_CLOCK : clock;
    }

    @Autowired
    public AdaptivePracticeService(AdaptivePracticeMapper mapper, ObjectMapper json, ObjectProvider<Clock> clockProvider) {
        this(mapper, json, clockProvider == null ? null : clockProvider.getIfAvailable());
    }

    public List<Item> recommend(long userId, Long courseId, int limit) {
        if (limit < 1 || limit > 30) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "专项练习数量必须在1到30之间");
        var rows = mapper.candidates(userId, courseId, Math.min(100, limit * 3));
        Map<Long, Double> unlockMastery = new HashMap<>();
        Map<Long, Double> effectiveMasteryByPoint = new HashMap<>();
        List<AdaptivePracticeMapper.UserMasteryRow> allMastery = mapper.allUserMastery(userId);
        if (allMastery != null) {
            for (var m : allMastery) {
                if (m != null && m.knowledgePointId() != null) {
                    var snap = retentionPolicy.evaluate(m.masteryScore(), m.peakMastery(), m.lastStudiedAt(), clock);
                    unlockMastery.put(m.knowledgePointId(), Math.max(snap.peakMastery(), snap.effectiveMastery()));
                    effectiveMasteryByPoint.put(m.knowledgePointId(), snap.effectiveMastery());
                }
            }
        }
        for (var row : rows) {
            Long kpId = row.getKnowledgePointId();
            if (kpId != null && !effectiveMasteryByPoint.containsKey(kpId)) {
                var snap = retentionPolicy.evaluate(row.getMastery(), row.getPeakMastery(), row.getLastStudiedAt(), clock);
                effectiveMasteryByPoint.put(kpId, snap.effectiveMastery());
                unlockMastery.putIfAbsent(kpId, Math.max(snap.peakMastery(), snap.effectiveMastery()));
            }
        }
        return rows.stream().map(row -> {
            double effectiveMastery = row.getKnowledgePointId() != null && effectiveMasteryByPoint.containsKey(row.getKnowledgePointId())
                    ? effectiveMasteryByPoint.get(row.getKnowledgePointId())
                    : (row.getMastery() == null ? 0.0 : row.getMastery());
            double score = (100 - effectiveMastery) * .5
                    + (row.getWrongCount() == null ? 0 : row.getWrongCount()) * 12
                    + (Boolean.TRUE.equals(row.getDue()) ? 25 : 0)
                    + (row.getDifficulty() == null ? 2 : row.getDifficulty()) * 2;
            List<Long> prerequisites = readPrerequisites(row.getPrerequisitesJson());
            List<Long> blocked = prerequisites.stream()
                    .filter(id -> unlockMastery.getOrDefault(id, 0.0) < MasteryRetentionPolicy.MASTERED_THRESHOLD)
                    .toList();
            String reason = Boolean.TRUE.equals(row.getDue()) ? "该题关联错题已到复习时间"
                    : row.getWrongCount() != null && row.getWrongCount() > 0 ? "该题关联错题累计答错 " + row.getWrongCount() + " 次"
                    : effectiveMastery < 60 ? "关联知识点掌握度为 " + Math.round(effectiveMastery) + "%" : "该知识点暂缺少稳定答题记录";
            if (!blocked.isEmpty()) reason += "；先修知识点尚未完全掌握";
            return new Item(row.getQuestionId(), row.getStem(), row.getKnowledgePointId(), row.getKnowledgePointName(),
                    row.getDifficulty(), effectiveMastery, row.getWrongCount(), Boolean.TRUE.equals(row.getDue()),
                    Math.round(score * 100) / 100.0, reason);
        }).sorted(Comparator.comparingDouble(Item::score).reversed().thenComparing(Item::questionId)).limit(limit).toList();
    }
    private List<Long> readPrerequisites(String value){if(value==null||value.isBlank())return List.of();try{return json.readValue(value,new TypeReference<>(){});}catch(Exception e){return List.of();}}
    public record Item(Long questionId,String stem,Long knowledgePointId,String knowledgePointName,Integer difficulty,Double mastery,Integer wrongCount,boolean due,double score,String reason){}
}
