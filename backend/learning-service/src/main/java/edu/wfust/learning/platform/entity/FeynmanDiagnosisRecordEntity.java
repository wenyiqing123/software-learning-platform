package edu.wfust.learning.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 学生费曼自检主观理解评估沉淀记录。
 */
@TableName("feynman_diagnosis_record")
public class FeynmanDiagnosisRecordEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long knowledgePointId;
    private Integer coveredCount;
    private Integer missingCount;
    private Integer misconceptionCount;
    private BigDecimal comprehensionScore;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getKnowledgePointId() { return knowledgePointId; }
    public void setKnowledgePointId(Long knowledgePointId) { this.knowledgePointId = knowledgePointId; }
    public Integer getCoveredCount() { return coveredCount; }
    public void setCoveredCount(Integer coveredCount) { this.coveredCount = coveredCount; }
    public Integer getMissingCount() { return missingCount; }
    public void setMissingCount(Integer missingCount) { this.missingCount = missingCount; }
    public Integer getMisconceptionCount() { return misconceptionCount; }
    public void setMisconceptionCount(Integer misconceptionCount) { this.misconceptionCount = misconceptionCount; }
    public BigDecimal getComprehensionScore() { return comprehensionScore; }
    public void setComprehensionScore(BigDecimal comprehensionScore) { this.comprehensionScore = comprehensionScore; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
