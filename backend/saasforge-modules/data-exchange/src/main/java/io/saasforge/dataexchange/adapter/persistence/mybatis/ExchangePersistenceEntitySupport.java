package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;

import java.time.Instant;

abstract class AbstractScopedResourceEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("app_id")
    private Long appId;

    @TableField("metadata_scope")
    private String metadataScope;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("current_published_version_id")
    private Long currentPublishedVersionId;

    @TableField("enabled")
    private boolean enabled;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getAppId() {
        return appId;
    }

    public void setAppId(Long appId) {
        this.appId = appId;
    }

    public String getMetadataScope() {
        return metadataScope;
    }

    public void setMetadataScope(String metadataScope) {
        this.metadataScope = metadataScope;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getCurrentPublishedVersionId() {
        return currentPublishedVersionId;
    }

    public void setCurrentPublishedVersionId(Long currentPublishedVersionId) {
        this.currentPublishedVersionId = currentPublishedVersionId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

}

abstract class AbstractVersionEntity {
    @TableField(exist = false)
    private Long ownerAppId;
    @TableField(exist = false)
    private Long ownerTenantId;
    @TableField(exist = false)
    private String ownerScope;
    public Long getOwnerAppId() { return ownerAppId; }
    public void setOwnerAppId(Long value) { this.ownerAppId = value; }
    public Long getOwnerTenantId() { return ownerTenantId; }
    public void setOwnerTenantId(Long value) { this.ownerTenantId = value; }
    public String getOwnerScope() { return ownerScope; }
    public void setOwnerScope(String value) { this.ownerScope = value; }


    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("version_no")
    private int versionNo;

    @TableField("source")
    private String source;

    @TableField("content_digest")
    private String contentDigest;

    @TableField("status")
    private String status;

    @TableField("created_by")
    private Long createdBy;

    @TableField("last_edited_by")
    private Long lastEditedBy;

    @TableField("submitted_by")
    private Long submittedBy;

    @TableField("approved_by")
    private Long approvedBy;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("submitted_at")
    private Instant submittedAt;

    @TableField("decided_at")
    private Instant decidedAt;

    @TableField("code_registration_actor_type")
    private String codeRegistrationActorType;

    @TableField("code_registration_actor_id")
    private Long codeRegistrationActorId;

    @TableField("code_registration_execution_ref")
    private String codeRegistrationExecutionRef;

    @TableField("code_registration_at")
    private Instant codeRegistrationAt;

    @TableField("code_publication_actor_type")
    private String codePublicationActorType;

    @TableField("code_publication_actor_id")
    private Long codePublicationActorId;

    @TableField("code_publication_execution_ref")
    private String codePublicationExecutionRef;

    @TableField("code_publication_at")
    private Instant codePublicationAt;

    @TableField("code_retirement_actor_type")
    private String codeRetirementActorType;

    @TableField("code_retirement_actor_id")
    private Long codeRetirementActorId;

    @TableField("code_retirement_execution_ref")
    private String codeRetirementExecutionRef;

    @TableField("code_retirement_at")
    private Instant codeRetirementAt;

    public String getCodeRegistrationActorType() {
        return codeRegistrationActorType;
    }

    public void setCodeRegistrationActorType(String codeRegistrationActorType) {
        this.codeRegistrationActorType = codeRegistrationActorType;
    }

    public Long getCodeRegistrationActorId() {
        return codeRegistrationActorId;
    }

    public void setCodeRegistrationActorId(Long codeRegistrationActorId) {
        this.codeRegistrationActorId = codeRegistrationActorId;
    }

    public String getCodeRegistrationExecutionRef() {
        return codeRegistrationExecutionRef;
    }

    public void setCodeRegistrationExecutionRef(String codeRegistrationExecutionRef) {
        this.codeRegistrationExecutionRef = codeRegistrationExecutionRef;
    }

    public Instant getCodeRegistrationAt() {
        return codeRegistrationAt;
    }

    public void setCodeRegistrationAt(Instant codeRegistrationAt) {
        this.codeRegistrationAt = codeRegistrationAt;
    }

    public String getCodePublicationActorType() {
        return codePublicationActorType;
    }

    public void setCodePublicationActorType(String codePublicationActorType) {
        this.codePublicationActorType = codePublicationActorType;
    }

    public Long getCodePublicationActorId() {
        return codePublicationActorId;
    }

    public void setCodePublicationActorId(Long codePublicationActorId) {
        this.codePublicationActorId = codePublicationActorId;
    }

    public String getCodePublicationExecutionRef() {
        return codePublicationExecutionRef;
    }

    public void setCodePublicationExecutionRef(String codePublicationExecutionRef) {
        this.codePublicationExecutionRef = codePublicationExecutionRef;
    }

    public Instant getCodePublicationAt() {
        return codePublicationAt;
    }

    public void setCodePublicationAt(Instant codePublicationAt) {
        this.codePublicationAt = codePublicationAt;
    }

    public String getCodeRetirementActorType() {
        return codeRetirementActorType;
    }

    public void setCodeRetirementActorType(String codeRetirementActorType) {
        this.codeRetirementActorType = codeRetirementActorType;
    }

    public Long getCodeRetirementActorId() {
        return codeRetirementActorId;
    }

    public void setCodeRetirementActorId(Long codeRetirementActorId) {
        this.codeRetirementActorId = codeRetirementActorId;
    }

    public String getCodeRetirementExecutionRef() {
        return codeRetirementExecutionRef;
    }

    public void setCodeRetirementExecutionRef(String codeRetirementExecutionRef) {
        this.codeRetirementExecutionRef = codeRetirementExecutionRef;
    }

    public Instant getCodeRetirementAt() {
        return codeRetirementAt;
    }

    public void setCodeRetirementAt(Instant codeRetirementAt) {
        this.codeRetirementAt = codeRetirementAt;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(int versionNo) {
        this.versionNo = versionNo;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getContentDigest() {
        return contentDigest;
    }

    public void setContentDigest(String contentDigest) {
        this.contentDigest = contentDigest;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Long createdBy) {
        this.createdBy = createdBy;
    }

    public Long getLastEditedBy() {
        return lastEditedBy;
    }

    public void setLastEditedBy(Long lastEditedBy) {
        this.lastEditedBy = lastEditedBy;
    }

    public Long getSubmittedBy() {
        return submittedBy;
    }

    public void setSubmittedBy(Long submittedBy) {
        this.submittedBy = submittedBy;
    }

    public Long getApprovedBy() {
        return approvedBy;
    }

    public void setApprovedBy(Long approvedBy) {
        this.approvedBy = approvedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public void setSubmittedAt(Instant submittedAt) {
        this.submittedAt = submittedAt;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public void setDecidedAt(Instant decidedAt) {
        this.decidedAt = decidedAt;
    }

}
