package io.saasforge.contract.adapter.persistence.mybatis;

import java.time.Instant;

public class ContractTemplateChangeEntity {
    private Long id;
    private Long appId;
    private Long templateId;
    private Long versionId;
    private String action;
    private Long operatorId;
    private String snapshot;
    private String reason;
    private Instant createdAt;

    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { this.appId = value; }
    public Long getTemplateId() { return templateId; }
    public void setTemplateId(Long value) { this.templateId = value; }
    public Long getVersionId() { return versionId; }
    public void setVersionId(Long value) { this.versionId = value; }
    public String getAction() { return action; }
    public void setAction(String value) { this.action = value; }
    public Long getOperatorId() { return operatorId; }
    public void setOperatorId(Long value) { this.operatorId = value; }
    public String getSnapshot() { return snapshot; }
    public void setSnapshot(String value) { this.snapshot = value; }
    public String getReason() { return reason; }
    public void setReason(String value) { this.reason = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
}
