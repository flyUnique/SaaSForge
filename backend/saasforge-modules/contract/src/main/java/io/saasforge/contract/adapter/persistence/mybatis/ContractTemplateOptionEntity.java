package io.saasforge.contract.adapter.persistence.mybatis;

import java.time.Instant;

public class ContractTemplateOptionEntity {
    private Long id;
    private Long appId;
    private Long templateVersionId;
    private Long referenceId;
    private Boolean defaultOption;
    private Instant createdAt;
    private Instant updatedAt;
    private Long versionNo;

    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { this.appId = value; }
    public Long getTemplateVersionId() { return templateVersionId; }
    public void setTemplateVersionId(Long value) { this.templateVersionId = value; }
    public Long getReferenceId() { return referenceId; }
    public void setReferenceId(Long value) { this.referenceId = value; }
    public Boolean getDefaultOption() { return defaultOption; }
    public void setDefaultOption(Boolean value) { this.defaultOption = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { this.updatedAt = value; }
    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { this.versionNo = value; }
}
