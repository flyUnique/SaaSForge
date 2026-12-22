package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "oauth_authorization_attempt", autoResultMap = true)
public class OAuthAuthorizationAttemptEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField(value = "app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long appId;
    @TableField(value = "tenant_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long tenantId;
    @TableField(value = "credential_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long credentialId;
    @TableField(value = "credential_version", updateStrategy = FieldStrategy.ALWAYS)
    private Long credentialVersion;
    @TableField(value = "registration_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long registrationId;
    @TableField(value = "connection_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionId;
    @TableField(value = "connection_version", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionVersion;
    @TableField(value = "policy_generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long policyGeneration;
    @TableField(value = "requested_by", updateStrategy = FieldStrategy.ALWAYS)
    private Long requestedBy;
    @TableField(value = "session_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long sessionId;
    @TableField(value = "state_hash", updateStrategy = FieldStrategy.ALWAYS)
    private String stateHash;
    @TableField(value = "browser_proof_hash", updateStrategy = FieldStrategy.ALWAYS)
    private String browserProofHash;
    @TableField(value = "callback_proof_hash", updateStrategy = FieldStrategy.ALWAYS)
    private String callbackProofHash;
    @TableField(value = "requested_scopes", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String requestedScopes;
    @TableField(value = "requested_audiences", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String requestedAudiences;
    @TableField(value = "audience", updateStrategy = FieldStrategy.ALWAYS)
    private String audience;
    @TableField(value = "response_mode", updateStrategy = FieldStrategy.ALWAYS)
    private String responseMode;
    @TableField(value = "verifier_ciphertext", updateStrategy = FieldStrategy.ALWAYS)
    private String verifierCiphertext;
    @TableField(value = "verifier_nonce", updateStrategy = FieldStrategy.ALWAYS)
    private String verifierNonce;
    @TableField(value = "verifier_key_version", updateStrategy = FieldStrategy.ALWAYS)
    private String verifierKeyVersion;
    @TableField(value = "callback_ciphertext", updateStrategy = FieldStrategy.ALWAYS)
    private String callbackCiphertext;
    @TableField(value = "callback_nonce", updateStrategy = FieldStrategy.ALWAYS)
    private String callbackNonce;
    @TableField(value = "callback_key_version", updateStrategy = FieldStrategy.ALWAYS)
    private String callbackKeyVersion;
    @TableField(value = "status", updateStrategy = FieldStrategy.ALWAYS)
    private String status;
    @TableField(value = "expires_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant expiresAt;
    @TableField(value = "callback_received_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant callbackReceivedAt;
    @TableField(value = "exchange_deadline", updateStrategy = FieldStrategy.ALWAYS)
    private Instant exchangeDeadline;
    @TableField(value = "consumed_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant consumedAt;
    @TableField(value = "operation_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long operationId;
    @TableField(value = "error_code", updateStrategy = FieldStrategy.ALWAYS)
    private String errorCode;
    @TableField(value = "version_no", updateStrategy = FieldStrategy.ALWAYS)
    private Long versionNo;
    @TableField(value = "execution_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String executionReference;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant createdAt;
    @TableField(value = "updated_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long value) { id = value; }

    public Long getAppId() { return appId; }
    public void setAppId(Long value) { appId = value; }

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId = value; }

    public Long getCredentialId() { return credentialId; }
    public void setCredentialId(Long value) { credentialId = value; }

    public Long getCredentialVersion() { return credentialVersion; }
    public void setCredentialVersion(Long value) { credentialVersion = value; }

    public Long getRegistrationId() { return registrationId; }
    public void setRegistrationId(Long value) { registrationId = value; }

    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long value) { connectionId = value; }

    public Long getConnectionVersion() { return connectionVersion; }
    public void setConnectionVersion(Long value) { connectionVersion = value; }

    public Long getPolicyGeneration() { return policyGeneration; }
    public void setPolicyGeneration(Long value) { policyGeneration = value; }

    public Long getRequestedBy() { return requestedBy; }
    public void setRequestedBy(Long value) { requestedBy = value; }

    public Long getSessionId() { return sessionId; }
    public void setSessionId(Long value) { sessionId = value; }

    public String getStateHash() { return stateHash; }
    public void setStateHash(String value) { stateHash = value; }

    public String getBrowserProofHash() { return browserProofHash; }
    public void setBrowserProofHash(String value) { browserProofHash = value; }

    public String getCallbackProofHash() { return callbackProofHash; }
    public void setCallbackProofHash(String value) { callbackProofHash = value; }

    public String getRequestedScopes() { return requestedScopes; }
    public void setRequestedScopes(String value) { requestedScopes = value; }

    public String getRequestedAudiences() { return requestedAudiences; }
    public void setRequestedAudiences(String value) { requestedAudiences = value; }

    public String getAudience() { return audience; }
    public void setAudience(String value) { audience = value; }

    public String getResponseMode() { return responseMode; }
    public void setResponseMode(String value) { responseMode = value; }

    public String getVerifierCiphertext() { return verifierCiphertext; }
    public void setVerifierCiphertext(String value) { verifierCiphertext = value; }

    public String getVerifierNonce() { return verifierNonce; }
    public void setVerifierNonce(String value) { verifierNonce = value; }

    public String getVerifierKeyVersion() { return verifierKeyVersion; }
    public void setVerifierKeyVersion(String value) { verifierKeyVersion = value; }

    public String getCallbackCiphertext() { return callbackCiphertext; }
    public void setCallbackCiphertext(String value) { callbackCiphertext = value; }

    public String getCallbackNonce() { return callbackNonce; }
    public void setCallbackNonce(String value) { callbackNonce = value; }

    public String getCallbackKeyVersion() { return callbackKeyVersion; }
    public void setCallbackKeyVersion(String value) { callbackKeyVersion = value; }

    public String getStatus() { return status; }
    public void setStatus(String value) { status = value; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant value) { expiresAt = value; }

    public Instant getCallbackReceivedAt() { return callbackReceivedAt; }
    public void setCallbackReceivedAt(Instant value) { callbackReceivedAt = value; }

    public Instant getExchangeDeadline() { return exchangeDeadline; }
    public void setExchangeDeadline(Instant value) { exchangeDeadline = value; }

    public Instant getConsumedAt() { return consumedAt; }
    public void setConsumedAt(Instant value) { consumedAt = value; }

    public Long getOperationId() { return operationId; }
    public void setOperationId(Long value) { operationId = value; }

    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String value) { errorCode = value; }

    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { versionNo = value; }

    public String getExecutionReference() { return executionReference; }
    public void setExecutionReference(String value) { executionReference = value; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }

    @Override public String toString() { return "OAuthAuthorizationAttemptEntity[REDACTED]"; }
}
