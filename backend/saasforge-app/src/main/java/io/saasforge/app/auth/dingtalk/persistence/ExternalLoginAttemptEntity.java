package io.saasforge.app.auth.dingtalk.persistence;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;
@TableName("auth_external_login_attempt")
public class ExternalLoginAttemptEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("source_app_id")
    private Long sourceAppId;
    @TableField("tenant_id")
    private Long tenantId;
    @TableField("client_code")
    private String clientCode;
    @TableField("source_code")
    private String sourceCode;
    @TableField("enterprise_namespace")
    private String enterpriseNamespace;
    @TableField("attempt_code")
    private String attemptCode;
    @TableField("challenge_digest")
    private String challengeDigest;
    @TableField("status")
    private String status;
    @TableField("request_reference")
    private String requestReference;
    @TableField("requested_at")
    private Instant requestedAt;
    @TableField("expires_at")
    private Instant expiresAt;
    @TableField("external_identity_id")
    private Long externalIdentityId;
    @TableField("verified_user_id")
    private Long verifiedUserId;
    @TableField("verified_authentication_version")
    private Long verifiedAuthenticationVersion;
    @TableField("verified_at")
    private Instant verifiedAt;
    @TableField("token_expires_at")
    private Instant tokenExpiresAt;
    @TableField("exchange_digest")
    private String exchangeDigest;
    @TableField("exchange_expires_at")
    private Instant exchangeExpiresAt;
    @TableField("consumed_at")
    private Instant consumedAt;
    @TableField("failure_code")
    private String failureCode;
    @TableField("version_no")
    private Long versionNo;
    public Long getId() { return id; }
    public void setId(Long value) { id = value; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long value) { sourceAppId = value; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId = value; }
    public String getClientCode() { return clientCode; }
    public void setClientCode(String value) { clientCode = value; }
    public String getSourceCode() { return sourceCode; }
    public void setSourceCode(String value) { sourceCode = value; }
    public String getEnterpriseNamespace() { return enterpriseNamespace; }
    public void setEnterpriseNamespace(String value) { enterpriseNamespace = value; }
    public String getAttemptCode() { return attemptCode; }
    public void setAttemptCode(String value) { attemptCode = value; }
    public String getChallengeDigest() { return challengeDigest; }
    public void setChallengeDigest(String value) { challengeDigest = value; }
    public String getStatus() { return status; }
    public void setStatus(String value) { status = value; }
    public String getRequestReference() { return requestReference; }
    public void setRequestReference(String value) { requestReference = value; }
    public Instant getRequestedAt() { return requestedAt; }
    public void setRequestedAt(Instant value) { requestedAt = value; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant value) { expiresAt = value; }
    public Long getExternalIdentityId() { return externalIdentityId; }
    public void setExternalIdentityId(Long value) { externalIdentityId = value; }
    public Long getVerifiedUserId() { return verifiedUserId; }
    public void setVerifiedUserId(Long value) { verifiedUserId = value; }
    public Long getVerifiedAuthenticationVersion() { return verifiedAuthenticationVersion; }
    public void setVerifiedAuthenticationVersion(Long value) { verifiedAuthenticationVersion = value; }
    public Instant getVerifiedAt() { return verifiedAt; }
    public void setVerifiedAt(Instant value) { verifiedAt = value; }
    public Instant getTokenExpiresAt() { return tokenExpiresAt; }
    public void setTokenExpiresAt(Instant value) { tokenExpiresAt = value; }
    public String getExchangeDigest() { return exchangeDigest; }
    public void setExchangeDigest(String value) { exchangeDigest = value; }
    public Instant getExchangeExpiresAt() { return exchangeExpiresAt; }
    public void setExchangeExpiresAt(Instant value) { exchangeExpiresAt = value; }
    public Instant getConsumedAt() { return consumedAt; }
    public void setConsumedAt(Instant value) { consumedAt = value; }
    public String getFailureCode() { return failureCode; }
    public void setFailureCode(String value) { failureCode = value; }
    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { versionNo = value; }
}
