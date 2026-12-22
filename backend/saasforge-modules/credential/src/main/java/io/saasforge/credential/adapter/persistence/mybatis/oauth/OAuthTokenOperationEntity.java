package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "oauth_token_operation", autoResultMap = true)
public class OAuthTokenOperationEntity {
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
    @TableField(value = "policy_generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long policyGeneration;
    @TableField(value = "registration_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long registrationId;
    @TableField(value = "cache_owner", updateStrategy = FieldStrategy.ALWAYS)
    private String cacheOwner;
    @TableField(value = "connection_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionId;
    @TableField(value = "connection_generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionGeneration;
    @TableField(value = "binding_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long bindingId;
    @TableField(value = "binding_generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long bindingGeneration;
    @TableField(value = "consumer_type", updateStrategy = FieldStrategy.ALWAYS)
    private String consumerType;
    @TableField(value = "consumer_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long consumerId;
    @TableField(value = "consumer_version", updateStrategy = FieldStrategy.ALWAYS)
    private Long consumerVersion;
    @TableField(value = "use_purpose", updateStrategy = FieldStrategy.ALWAYS)
    private String usePurpose;
    @TableField(value = "resource_target", updateStrategy = FieldStrategy.ALWAYS)
    private String resourceTarget;
    @TableField(value = "tls_identity", updateStrategy = FieldStrategy.ALWAYS)
    private String tlsIdentity;
    @TableField(value = "refresh_grant_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long refreshGrantId;
    @TableField(value = "refresh_version", updateStrategy = FieldStrategy.ALWAYS)
    private Long refreshVersion;
    @TableField(value = "authorization_attempt_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long authorizationAttemptId;
    @TableField(value = "generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long generation;
    @TableField(value = "cache_key", updateStrategy = FieldStrategy.ALWAYS)
    private String cacheKey;
    @TableField(value = "operation_kind", updateStrategy = FieldStrategy.ALWAYS)
    private String operationKind;
    @TableField(value = "status", updateStrategy = FieldStrategy.ALWAYS)
    private String status;
    @TableField(value = "requested_scopes", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String requestedScopes;
    @TableField(value = "audience", updateStrategy = FieldStrategy.ALWAYS)
    private String audience;
    @TableField(value = "requested_by", updateStrategy = FieldStrategy.ALWAYS)
    private Long requestedBy;
    @TableField(value = "requested_execution_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String requestedExecutionReference;
    @TableField(value = "execution_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String executionReference;
    @TableField(value = "deadline", updateStrategy = FieldStrategy.ALWAYS)
    private Instant deadline;
    @TableField(value = "dispatched_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant dispatchedAt;
    @TableField(value = "returned_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant returnedAt;
    @TableField(value = "response_status", updateStrategy = FieldStrategy.ALWAYS)
    private Integer responseStatus;
    @TableField(value = "returned_ciphertext", updateStrategy = FieldStrategy.ALWAYS)
    private String returnedCiphertext;
    @TableField(value = "returned_nonce", updateStrategy = FieldStrategy.ALWAYS)
    private String returnedNonce;
    @TableField(value = "returned_key_version", updateStrategy = FieldStrategy.ALWAYS)
    private String returnedKeyVersion;
    @TableField(value = "revocation_session_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long revocationSessionId;
    @TableField(value = "revocation_ciphertext", updateStrategy = FieldStrategy.ALWAYS)
    private String revocationCiphertext;
    @TableField(value = "revocation_nonce", updateStrategy = FieldStrategy.ALWAYS)
    private String revocationNonce;
    @TableField(value = "revocation_key_version", updateStrategy = FieldStrategy.ALWAYS)
    private String revocationKeyVersion;
    @TableField(value = "error_code", updateStrategy = FieldStrategy.ALWAYS)
    private String errorCode;
    @TableField(value = "version_no", updateStrategy = FieldStrategy.ALWAYS)
    private Long versionNo;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant createdAt;
    @TableField(value = "updated_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant updatedAt;

    public Long getRevocationSessionId() { return revocationSessionId; }
    public void setRevocationSessionId(Long value) { revocationSessionId = value; }

    public String getRevocationCiphertext() { return revocationCiphertext; }
    public void setRevocationCiphertext(String value) { revocationCiphertext = value; }

    public String getRevocationNonce() { return revocationNonce; }
    public void setRevocationNonce(String value) { revocationNonce = value; }

    public String getRevocationKeyVersion() { return revocationKeyVersion; }
    public void setRevocationKeyVersion(String value) { revocationKeyVersion = value; }

    @TableField(value = "execution_timeout_seconds", updateStrategy = FieldStrategy.ALWAYS)
    private Integer executionTimeoutSeconds;
    @TableField(value = "execution_started_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant executionStartedAt;
    @TableField(value = "execution_deadline", updateStrategy = FieldStrategy.ALWAYS)
    private Instant executionDeadline;
    @TableField(value = "execution_job_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long executionJobId;
    @TableField(value = "execution_job_attempt", updateStrategy = FieldStrategy.ALWAYS)
    private Integer executionJobAttempt;

    public Integer getExecutionTimeoutSeconds() { return executionTimeoutSeconds; }
    public void setExecutionTimeoutSeconds(Integer value) { executionTimeoutSeconds = value; }
    public Instant getExecutionStartedAt() { return executionStartedAt; }
    public void setExecutionStartedAt(Instant value) { executionStartedAt = value; }
    public Instant getExecutionDeadline() { return executionDeadline; }
    public void setExecutionDeadline(Instant value) { executionDeadline = value; }
    public Long getExecutionJobId() { return executionJobId; }
    public void setExecutionJobId(Long value) { executionJobId = value; }
    public Integer getExecutionJobAttempt() { return executionJobAttempt; }
    public void setExecutionJobAttempt(Integer value) { executionJobAttempt = value; }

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

    public Long getPolicyGeneration() { return policyGeneration; }
    public void setPolicyGeneration(Long value) { policyGeneration = value; }

    public Long getRegistrationId() { return registrationId; }
    public void setRegistrationId(Long value) { registrationId = value; }

    public String getCacheOwner() { return cacheOwner; }
    public void setCacheOwner(String value) { cacheOwner = value; }

    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long value) { connectionId = value; }

    public Long getConnectionGeneration() { return connectionGeneration; }
    public void setConnectionGeneration(Long value) { connectionGeneration = value; }

    public Long getBindingId() { return bindingId; }
    public void setBindingId(Long value) { bindingId = value; }

    public Long getBindingGeneration() { return bindingGeneration; }
    public void setBindingGeneration(Long value) { bindingGeneration = value; }

    public String getConsumerType() { return consumerType; }
    public void setConsumerType(String value) { consumerType = value; }

    public Long getConsumerId() { return consumerId; }
    public void setConsumerId(Long value) { consumerId = value; }

    public Long getConsumerVersion() { return consumerVersion; }
    public void setConsumerVersion(Long value) { consumerVersion = value; }

    public String getUsePurpose() { return usePurpose; }
    public void setUsePurpose(String value) { usePurpose = value; }

    public String getResourceTarget() { return resourceTarget; }
    public void setResourceTarget(String value) { resourceTarget = value; }

    public String getTlsIdentity() { return tlsIdentity; }
    public void setTlsIdentity(String value) { tlsIdentity = value; }

    public Long getRefreshGrantId() { return refreshGrantId; }
    public void setRefreshGrantId(Long value) { refreshGrantId = value; }

    public Long getRefreshVersion() { return refreshVersion; }
    public void setRefreshVersion(Long value) { refreshVersion = value; }

    public Long getAuthorizationAttemptId() { return authorizationAttemptId; }
    public void setAuthorizationAttemptId(Long value) { authorizationAttemptId = value; }

    public Long getGeneration() { return generation; }
    public void setGeneration(Long value) { generation = value; }

    public String getCacheKey() { return cacheKey; }
    public void setCacheKey(String value) { cacheKey = value; }

    public String getOperationKind() { return operationKind; }
    public void setOperationKind(String value) { operationKind = value; }

    public String getStatus() { return status; }
    public void setStatus(String value) { status = value; }

    public String getRequestedScopes() { return requestedScopes; }
    public void setRequestedScopes(String value) { requestedScopes = value; }

    public String getAudience() { return audience; }
    public void setAudience(String value) { audience = value; }

    public Long getRequestedBy() { return requestedBy; }
    public void setRequestedBy(Long value) { requestedBy = value; }

    public String getExecutionReference() { return executionReference; }
    public void setExecutionReference(String value) { executionReference = value; }

    public Instant getDeadline() { return deadline; }
    public void setDeadline(Instant value) { deadline = value; }

    public Instant getDispatchedAt() { return dispatchedAt; }
    public void setDispatchedAt(Instant value) { dispatchedAt = value; }

    public Instant getReturnedAt() { return returnedAt; }
    public void setReturnedAt(Instant value) { returnedAt = value; }

    public Integer getResponseStatus() { return responseStatus; }
    public void setResponseStatus(Integer value) { responseStatus = value; }

    public String getReturnedCiphertext() { return returnedCiphertext; }
    public void setReturnedCiphertext(String value) { returnedCiphertext = value; }

    public String getReturnedNonce() { return returnedNonce; }
    public void setReturnedNonce(String value) { returnedNonce = value; }

    public String getReturnedKeyVersion() { return returnedKeyVersion; }
    public void setReturnedKeyVersion(String value) { returnedKeyVersion = value; }

    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String value) { errorCode = value; }

    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { versionNo = value; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }

    public String getRequestedExecutionReference() { return requestedExecutionReference; }
    public void setRequestedExecutionReference(String value) { requestedExecutionReference = value; }

    @Override public String toString() { return "OAuthTokenOperationEntity[REDACTED]"; }
}
