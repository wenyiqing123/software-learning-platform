package edu.wfust.learning.platform.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 错题 AI+三元组归因分析缓存实体。
 */
@TableName("wrong_question_analysis")
public class WrongQuestionAnalysisEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private Long questionId;
    private String lastWrongOption;
    private String errorType;
    private String rootCause;
    private String conceptContrast;
    private String relatedTriplesJson;
    private String remediationStepsJson;
    private String source;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getQuestionId() { return questionId; }
    public void setQuestionId(Long questionId) { this.questionId = questionId; }
    public String getLastWrongOption() { return lastWrongOption; }
    public void setLastWrongOption(String lastWrongOption) { this.lastWrongOption = lastWrongOption; }
    public String getErrorType() { return errorType; }
    public void setErrorType(String errorType) { this.errorType = errorType; }
    public String getRootCause() { return rootCause; }
    public void setRootCause(String rootCause) { this.rootCause = rootCause; }
    public String getConceptContrast() { return conceptContrast; }
    public void setConceptContrast(String conceptContrast) { this.conceptContrast = conceptContrast; }
    public String getRelatedTriplesJson() { return relatedTriplesJson; }
    public void setRelatedTriplesJson(String relatedTriplesJson) { this.relatedTriplesJson = relatedTriplesJson; }
    public String getRemediationStepsJson() { return remediationStepsJson; }
    public void setRemediationStepsJson(String remediationStepsJson) { this.remediationStepsJson = remediationStepsJson; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
