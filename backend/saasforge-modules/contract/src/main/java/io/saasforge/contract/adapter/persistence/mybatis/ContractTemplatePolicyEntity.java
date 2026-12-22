package io.saasforge.contract.adapter.persistence.mybatis;

import java.time.Instant;

public class ContractTemplatePolicyEntity {
    private Long id;
    private Long appId;
    private Long templateVersionId;
    private String signMode;
    private Integer signDeadlineDays;
    private Boolean allowRuntimeSelection;
    private Instant createdAt;
    private Instant updatedAt;
    private Long versionNo;

    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { this.appId = value; }
    public Long getTemplateVersionId() { return templateVersionId; }
    public void setTemplateVersionId(Long value) { this.templateVersionId = value; }
    public String getSignMode() { return signMode; }
    public void setSignMode(String value) { this.signMode = value; }
    public Integer getSignDeadlineDays() { return signDeadlineDays; }
    public void setSignDeadlineDays(Integer value) { this.signDeadlineDays = value; }
    public Boolean getAllowRuntimeSelection() { return allowRuntimeSelection; }
    public void setAllowRuntimeSelection(Boolean value) { this.allowRuntimeSelection = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { this.updatedAt = value; }
    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { this.versionNo = value; }
}
