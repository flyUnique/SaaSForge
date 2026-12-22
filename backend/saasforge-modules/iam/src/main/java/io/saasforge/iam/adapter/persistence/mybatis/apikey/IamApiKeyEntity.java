package io.saasforge.iam.adapter.persistence.mybatis.apikey;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("sys_api_key")
public class IamApiKeyEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("app_id")
    private Long appId;

    @TableField("user_id")
    private Long userId;

    @TableField("key_name")
    private String keyName;

    @TableField("key_prefix")
    private String keyPrefix;

    @TableField("key_last4")
    private String keyLast4;

    @TableField("key_hash")
    private String keyHash;

    @TableField("key_type")
    private String keyType;

    @TableField(value = "scenario_code", updateStrategy = FieldStrategy.ALWAYS)
    private String scenarioCode;

    @TableField(value = "no_expiry_reason", updateStrategy = FieldStrategy.ALWAYS)
    private String noExpiryReason;

    @TableField("status")
    private String status;

    @TableField(value = "allowed_ip_cidrs", updateStrategy = FieldStrategy.ALWAYS)
    private String allowedIpCidrs;

    @TableField(value = "expires_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant expiresAt;

    @TableField(value = "last_used_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastUsedAt;

    @TableField(value = "last_used_ip", updateStrategy = FieldStrategy.ALWAYS)
    private String lastUsedIp;

    @TableField(value = "last_failed_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastFailedAt;

    @TableField(value = "last_risk_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastRiskAt;

    @TableField(value = "risk_level", updateStrategy = FieldStrategy.ALWAYS)
    private String riskLevel;

    @TableField(value = "risk_summary", updateStrategy = FieldStrategy.ALWAYS)
    private String riskSummary;

    @TableField("failure_count")
    private Integer failureCount;

    @TableField("reset_count")
    private Integer resetCount;

    @TableField(value = "last_reset_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastResetAt;

    @TableField(value = "created_by", updateStrategy = FieldStrategy.ALWAYS)
    private Long createdBy;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    @TableField(value = "revoked_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant revokedAt;

    @TableField(value = "revoked_by", updateStrategy = FieldStrategy.ALWAYS)
    private Long revokedBy;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getAppId() {
        return appId;
    }

    public void setAppId(Long appId) {
        this.appId = appId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getKeyName() {
        return keyName;
    }

    public void setKeyName(String keyName) {
        this.keyName = keyName;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }

    public String getKeyLast4() {
        return keyLast4;
    }

    public void setKeyLast4(String keyLast4) {
        this.keyLast4 = keyLast4;
    }

    public String getKeyHash() {
        return keyHash;
    }

    public void setKeyHash(String keyHash) {
        this.keyHash = keyHash;
    }

    public String getKeyType() {
        return keyType;
    }

    public void setKeyType(String keyType) {
        this.keyType = keyType;
    }

    public String getScenarioCode() {
        return scenarioCode;
    }

    public void setScenarioCode(String scenarioCode) {
        this.scenarioCode = scenarioCode;
    }

    public String getNoExpiryReason() {
        return noExpiryReason;
    }

    public void setNoExpiryReason(String noExpiryReason) {
        this.noExpiryReason = noExpiryReason;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getAllowedIpCidrs() {
        return allowedIpCidrs;
    }

    public void setAllowedIpCidrs(String allowedIpCidrs) {
        this.allowedIpCidrs = allowedIpCidrs;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }

    public Instant getLastUsedAt() {
        return lastUsedAt;
    }

    public void setLastUsedAt(Instant lastUsedAt) {
        this.lastUsedAt = lastUsedAt;
    }

    public String getLastUsedIp() {
        return lastUsedIp;
    }

    public void setLastUsedIp(String lastUsedIp) {
        this.lastUsedIp = lastUsedIp;
    }

    public Instant getLastFailedAt() {
        return lastFailedAt;
    }

    public void setLastFailedAt(Instant lastFailedAt) {
        this.lastFailedAt = lastFailedAt;
    }

    public Instant getLastRiskAt() {
        return lastRiskAt;
    }

    public void setLastRiskAt(Instant lastRiskAt) {
        this.lastRiskAt = lastRiskAt;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(String riskLevel) {
        this.riskLevel = riskLevel;
    }

    public String getRiskSummary() {
        return riskSummary;
    }

    public void setRiskSummary(String riskSummary) {
        this.riskSummary = riskSummary;
    }

    public Integer getFailureCount() {
        return failureCount;
    }

    public void setFailureCount(Integer failureCount) {
        this.failureCount = failureCount;
    }

    public Integer getResetCount() {
        return resetCount;
    }

    public void setResetCount(Integer resetCount) {
        this.resetCount = resetCount;
    }

    public Instant getLastResetAt() {
        return lastResetAt;
    }

    public void setLastResetAt(Instant lastResetAt) {
        this.lastResetAt = lastResetAt;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(Long createdBy) {
        this.createdBy = createdBy;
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

    public Instant getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(Instant revokedAt) {
        this.revokedAt = revokedAt;
    }

    public Long getRevokedBy() {
        return revokedBy;
    }

    public void setRevokedBy(Long revokedBy) {
        this.revokedBy = revokedBy;
    }
}
