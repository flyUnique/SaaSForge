package io.saasforge.externalautomation.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;

@TableName("external_auth_challenge")
public class ExternalAuthChallengeEntity {

    @TableId(value = "challenge_id", type = IdType.ASSIGN_ID) private Long challengeId;
    @TableField("source_app_id") private Long sourceAppId;
    @TableField("tenant_id") private Long tenantId;
    @TableField("owner_type") private String ownerType;
    @TableField("owner_id") private Long ownerId;
    @TableField("external_site_account_id") private Long externalSiteAccountId;
    @TableField("job_id") private Long jobId;
    @TableField("credential_id") private Long credentialId;
    @TableField("material_version") private Long materialVersion;
    @TableField("account_binding_generation") private Long accountBindingGeneration;
    @TableField(value = "biz_type", updateStrategy = FieldStrategy.ALWAYS) private String bizType;
    @TableField(value = "biz_id", updateStrategy = FieldStrategy.ALWAYS) private String bizId;
    @TableField("challenge_type") private String challengeType;
    @TableField("status") private String status;
    @TableField("expires_at") private Instant expiresAt;
    @TableField(value = "checkpoint_ciphertext", updateStrategy = FieldStrategy.ALWAYS) private String checkpointCiphertext;
    @TableField(value = "checkpoint_key_version", updateStrategy = FieldStrategy.ALWAYS) private String checkpointKeyVersion;
    @TableField(value = "response_ciphertext", updateStrategy = FieldStrategy.ALWAYS) private String responseCiphertext;
    @TableField(value = "response_key_version", updateStrategy = FieldStrategy.ALWAYS) private String responseKeyVersion;
    @TableField("attempt_count") private int attemptCount;
    @TableField(value = "answered_by", updateStrategy = FieldStrategy.ALWAYS) private Long answeredBy;
    @TableField(value = "answered_by_type", updateStrategy = FieldStrategy.ALWAYS) private String answeredByType;
    @Version @TableField("version_no") private long versionNo;
    @TableField("created_at") private Instant createdAt;
    @TableField("updated_at") private Instant updatedAt;

    public Long getChallengeId() { return challengeId; } public void setChallengeId(Long value) { challengeId = value; }
    public Long getSourceAppId() { return sourceAppId; } public void setSourceAppId(Long value) { sourceAppId = value; }
    public Long getTenantId() { return tenantId; } public void setTenantId(Long value) { tenantId = value; }
    public String getOwnerType() { return ownerType; } public void setOwnerType(String value) { ownerType = value; }
    public Long getOwnerId() { return ownerId; } public void setOwnerId(Long value) { ownerId = value; }
    public Long getExternalSiteAccountId() { return externalSiteAccountId; } public void setExternalSiteAccountId(Long value) { externalSiteAccountId = value; }
    public Long getJobId() { return jobId; } public void setJobId(Long value) { jobId = value; }
    public String getBizType() { return bizType; } public void setBizType(String value) { bizType = value; }
    public String getBizId() { return bizId; } public void setBizId(String value) { bizId = value; }
    public String getChallengeType() { return challengeType; } public void setChallengeType(String value) { challengeType = value; }
    public String getStatus() { return status; } public void setStatus(String value) { status = value; }
    public Instant getExpiresAt() { return expiresAt; } public void setExpiresAt(Instant value) { expiresAt = value; }
    public String getCheckpointCiphertext() { return checkpointCiphertext; } public void setCheckpointCiphertext(String value) { checkpointCiphertext = value; }
    public String getResponseCiphertext() { return responseCiphertext; } public void setResponseCiphertext(String value) { responseCiphertext = value; }
    public String getCheckpointKeyVersion() { return checkpointKeyVersion; } public void setCheckpointKeyVersion(String value) { checkpointKeyVersion = value; }
    public String getResponseKeyVersion() { return responseKeyVersion; } public void setResponseKeyVersion(String value) { responseKeyVersion = value; }
    public int getAttemptCount() { return attemptCount; } public void setAttemptCount(int value) { attemptCount = value; }
    public String getAnsweredByType() { return answeredByType; } public void setAnsweredByType(String value) { answeredByType = value; }
    public Long getAnsweredBy() { return answeredBy; } public void setAnsweredBy(Long value) { answeredBy = value; }
    public long getVersionNo() { return versionNo; } public void setVersionNo(long value) { versionNo = value; }
    public Instant getCreatedAt() { return createdAt; } public void setCreatedAt(Instant value) { createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; } public void setUpdatedAt(Instant value) { updatedAt = value; }
    public Long getCredentialId() {return credentialId;} public void setCredentialId(Long value) {credentialId=value;}
    public Long getMaterialVersion() {return materialVersion;} public void setMaterialVersion(Long value) {materialVersion=value;}
    public Long getAccountBindingGeneration() {return accountBindingGeneration;} public void setAccountBindingGeneration(Long value) {accountBindingGeneration=value;}
}
