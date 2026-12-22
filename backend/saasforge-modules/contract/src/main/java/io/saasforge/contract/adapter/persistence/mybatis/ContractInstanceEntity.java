package io.saasforge.contract.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;

@TableName("contract_instance")
public class ContractInstanceEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("tenant_id") private Long tenantId;
    @TableField("source_app_id") private Long sourceAppId;
    @TableField("biz_type") private String bizType;
    @TableField("biz_id") private String bizId;
    @TableField("contract_no") private String contractNo;
    @TableField("template_id") private Long templateId;
    @TableField("template_version_id") private Long templateVersionId;
    @TableField("generated_file_code") private String generatedFileCode;
    @TableField("signed_file_code") private String signedFileCode;
    @TableField("status") private String status;
    @TableField("idempotency_key") private String idempotencyKey;
    @TableField("signing_entity_id") private Long signingEntityId;
    @TableField("signer_profile_id") private Long signerProfileId;
    @TableField("seal_profile_id") private Long sealProfileId;
    @TableField("variable_snapshot") private String variableSnapshot;
    @TableField("signing_entity_snapshot") private String signingEntitySnapshot;
    @TableField("signer_snapshot") private String signerSnapshot;
    @TableField("signing_policy_snapshot") private String signingPolicySnapshot;
    @TableField("sign_field_snapshot") private String signFieldSnapshot;
    @TableField("created_at") private Instant createdAt;
    @TableField("updated_at") private Instant updatedAt;
    @Version
    @TableField("version_no") private Long versionNo;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long sourceAppId) { this.sourceAppId = sourceAppId; }
    public String getBizType() { return bizType; }
    public void setBizType(String bizType) { this.bizType = bizType; }
    public String getBizId() { return bizId; }
    public void setBizId(String bizId) { this.bizId = bizId; }
    public String getContractNo() { return contractNo; }
    public void setContractNo(String contractNo) { this.contractNo = contractNo; }
    public Long getTemplateId() { return templateId; }
    public void setTemplateId(Long templateId) { this.templateId = templateId; }
    public Long getTemplateVersionId() { return templateVersionId; }
    public void setTemplateVersionId(Long templateVersionId) { this.templateVersionId = templateVersionId; }
    public String getGeneratedFileCode() { return generatedFileCode; }
    public void setGeneratedFileCode(String generatedFileCode) { this.generatedFileCode = generatedFileCode; }
    public String getSignedFileCode() { return signedFileCode; }
    public void setSignedFileCode(String signedFileCode) { this.signedFileCode = signedFileCode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public Long getSigningEntityId() { return signingEntityId; }
    public void setSigningEntityId(Long signingEntityId) { this.signingEntityId = signingEntityId; }
    public Long getSignerProfileId() { return signerProfileId; }
    public void setSignerProfileId(Long signerProfileId) { this.signerProfileId = signerProfileId; }
    public Long getSealProfileId() { return sealProfileId; }
    public void setSealProfileId(Long sealProfileId) { this.sealProfileId = sealProfileId; }
    public String getVariableSnapshot() { return variableSnapshot; }
    public void setVariableSnapshot(String variableSnapshot) { this.variableSnapshot = variableSnapshot; }
    public String getSigningEntitySnapshot() { return signingEntitySnapshot; }
    public void setSigningEntitySnapshot(String value) { this.signingEntitySnapshot = value; }
    public String getSignerSnapshot() { return signerSnapshot; }
    public void setSignerSnapshot(String signerSnapshot) { this.signerSnapshot = signerSnapshot; }
    public String getSigningPolicySnapshot() { return signingPolicySnapshot; }
    public void setSigningPolicySnapshot(String value) { this.signingPolicySnapshot = value; }
    public String getSignFieldSnapshot() { return signFieldSnapshot; }
    public void setSignFieldSnapshot(String value) { this.signFieldSnapshot = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long versionNo) { this.versionNo = versionNo; }
}
