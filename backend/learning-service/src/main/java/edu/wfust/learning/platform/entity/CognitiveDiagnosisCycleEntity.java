package edu.wfust.learning.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 多源认知诊断与个性化学习路径闭环周期快照。
 */
@TableName("cognitive_diagnosis_cycle")
public class CognitiveDiagnosisCycleEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long courseId;
    private String profileType;
    private String status;
    private BigDecimal thresholdScore;
    private String initialStateJson;
    private String recommendedPathJson;
    private String guidanceJson;
    private String rediagnosisStateJson;
    private BigDecimal averageGain;
    private Integer resolvedWeakCount;
    private LocalDateTime createdAt;
    private LocalDateTime rediagnosedAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getCourseId() { return courseId; }
    public void setCourseId(Long courseId) { this.courseId = courseId; }
    public String getProfileType() { return profileType; }
    public void setProfileType(String profileType) { this.profileType = profileType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public BigDecimal getThresholdScore() { return thresholdScore; }
    public void setThresholdScore(BigDecimal thresholdScore) { this.thresholdScore = thresholdScore; }
    public String getInitialStateJson() { return initialStateJson; }
    public void setInitialStateJson(String initialStateJson) { this.initialStateJson = initialStateJson; }
    public String getRecommendedPathJson() { return recommendedPathJson; }
    public void setRecommendedPathJson(String recommendedPathJson) { this.recommendedPathJson = recommendedPathJson; }
    public String getGuidanceJson() { return guidanceJson; }
    public void setGuidanceJson(String guidanceJson) { this.guidanceJson = guidanceJson; }
    public String getRediagnosisStateJson() { return rediagnosisStateJson; }
    public void setRediagnosisStateJson(String rediagnosisStateJson) { this.rediagnosisStateJson = rediagnosisStateJson; }
    public BigDecimal getAverageGain() { return averageGain; }
    public void setAverageGain(BigDecimal averageGain) { this.averageGain = averageGain; }
    public Integer getResolvedWeakCount() { return resolvedWeakCount; }
    public void setResolvedWeakCount(Integer resolvedWeakCount) { this.resolvedWeakCount = resolvedWeakCount; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getRediagnosedAt() { return rediagnosedAt; }
    public void setRediagnosedAt(LocalDateTime rediagnosedAt) { this.rediagnosedAt = rediagnosedAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
