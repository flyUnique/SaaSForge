package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "oauth_client_registration", autoResultMap = true)
public class OAuthClientRegistrationEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField(value = "app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long appId;
    @TableField(value = "tenant_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long tenantId;
    @TableField(value = "credential_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long credentialId;
    @TableField(value = "issuer", updateStrategy = FieldStrategy.ALWAYS)
    private String issuer;
    @TableField(value = "client_id", updateStrategy = FieldStrategy.ALWAYS)
    private String clientId;
    @TableField(value = "grant_type", updateStrategy = FieldStrategy.ALWAYS)
    private String grantType;
    @TableField(value = "client_authentication", updateStrategy = FieldStrategy.ALWAYS)
    private String clientAuthentication;
    @TableField(value = "authorization_endpoint", updateStrategy = FieldStrategy.ALWAYS)
    private String authorizationEndpoint;
    @TableField(value = "token_endpoint", updateStrategy = FieldStrategy.ALWAYS)
    private String tokenEndpoint;
    @TableField(value = "revocation_endpoint", updateStrategy = FieldStrategy.ALWAYS)
    private String revocationEndpoint;
    @TableField(value = "redirect_uri", updateStrategy = FieldStrategy.ALWAYS)
    private String redirectUri;
    @TableField(value = "response_mode", updateStrategy = FieldStrategy.ALWAYS)
    private String responseMode;
    @TableField(value = "supports_issuer_parameter", updateStrategy = FieldStrategy.ALWAYS)
    private Boolean supportsIssuerParameter;
    @TableField(value = "allowed_scopes", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String allowedScopes;
    @TableField(value = "allowed_audiences", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String allowedAudiences;
    @TableField(value = "fixed_token_ttl_seconds", updateStrategy = FieldStrategy.ALWAYS)
    private Integer fixedTokenTtlSeconds;
    @TableField(value = "token_timeout_seconds", updateStrategy = FieldStrategy.ALWAYS)
    private Integer tokenTimeoutSeconds;
    @TableField(value = "token_tls_binding_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long tokenTlsBindingId;
    @TableField(value = "maximum_response_bytes", updateStrategy = FieldStrategy.ALWAYS)
    private Integer maximumResponseBytes;
    @TableField(value = "certificate_bound_access_tokens", updateStrategy = FieldStrategy.ALWAYS)
    private Boolean certificateBoundAccessTokens;
    @TableField(value = "audience_parameter", updateStrategy = FieldStrategy.ALWAYS)
    private String audienceParameter;
    @TableField(value = "assertion_key_id", updateStrategy = FieldStrategy.ALWAYS)
    private String assertionKeyId;
    @TableField(value = "authorization_parameters", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String authorizationParameters;
    @TableField(value = "allow_private_network", updateStrategy = FieldStrategy.ALWAYS)
    private Boolean allowPrivateNetwork;
    @TableField(value = "policy_generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long policyGeneration;
    @TableField(value = "version_no", updateStrategy = FieldStrategy.ALWAYS)
    private Long versionNo;
    @TableField(value = "created_by_type", updateStrategy = FieldStrategy.ALWAYS)
    private String createdByType;
    @TableField(value = "created_by_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long createdById;
    @TableField(value = "created_execution_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String createdExecutionReference;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant createdAt;
    @TableField(value = "updated_by_type", updateStrategy = FieldStrategy.ALWAYS)
    private String updatedByType;
    @TableField(value = "updated_by_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long updatedById;
    @TableField(value = "updated_execution_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String updatedExecutionReference;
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

    public String getIssuer() { return issuer; }
    public void setIssuer(String value) { issuer = value; }

    public String getClientId() { return clientId; }
    public void setClientId(String value) { clientId = value; }

    public String getGrantType() { return grantType; }
    public void setGrantType(String value) { grantType = value; }

    public String getClientAuthentication() { return clientAuthentication; }
    public void setClientAuthentication(String value) { clientAuthentication = value; }

    public String getAuthorizationEndpoint() { return authorizationEndpoint; }
    public void setAuthorizationEndpoint(String value) { authorizationEndpoint = value; }

    public String getTokenEndpoint() { return tokenEndpoint; }
    public void setTokenEndpoint(String value) { tokenEndpoint = value; }

    public String getRevocationEndpoint() { return revocationEndpoint; }
    public void setRevocationEndpoint(String value) { revocationEndpoint = value; }

    public String getRedirectUri() { return redirectUri; }
    public void setRedirectUri(String value) { redirectUri = value; }

    public String getResponseMode() { return responseMode; }
    public void setResponseMode(String value) { responseMode = value; }

    public Boolean getSupportsIssuerParameter() { return supportsIssuerParameter; }
    public void setSupportsIssuerParameter(Boolean value) { supportsIssuerParameter = value; }

    public String getAllowedScopes() { return allowedScopes; }
    public void setAllowedScopes(String value) { allowedScopes = value; }

    public String getAllowedAudiences() { return allowedAudiences; }
    public void setAllowedAudiences(String value) { allowedAudiences = value; }

    public Integer getFixedTokenTtlSeconds() { return fixedTokenTtlSeconds; }
    public void setFixedTokenTtlSeconds(Integer value) { fixedTokenTtlSeconds = value; }

    public Integer getTokenTimeoutSeconds() { return tokenTimeoutSeconds; }
    public void setTokenTimeoutSeconds(Integer value) { tokenTimeoutSeconds = value; }

    public Long getTokenTlsBindingId() { return tokenTlsBindingId; }
    public void setTokenTlsBindingId(Long value) { tokenTlsBindingId = value; }

    public Integer getMaximumResponseBytes() { return maximumResponseBytes; }
    public void setMaximumResponseBytes(Integer value) { maximumResponseBytes = value; }

    public Boolean getCertificateBoundAccessTokens() { return certificateBoundAccessTokens; }
    public void setCertificateBoundAccessTokens(Boolean value) { certificateBoundAccessTokens = value; }

    public String getAudienceParameter() { return audienceParameter; }
    public void setAudienceParameter(String value) { audienceParameter = value; }

    public String getAssertionKeyId() { return assertionKeyId; }
    public void setAssertionKeyId(String value) { assertionKeyId = value; }

    public String getAuthorizationParameters() { return authorizationParameters; }
    public void setAuthorizationParameters(String value) { authorizationParameters = value; }

    public Boolean getAllowPrivateNetwork() { return allowPrivateNetwork; }
    public void setAllowPrivateNetwork(Boolean value) { allowPrivateNetwork = value; }

    public Long getPolicyGeneration() { return policyGeneration; }
    public void setPolicyGeneration(Long value) { policyGeneration = value; }

    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { versionNo = value; }

    public String getCreatedByType() { return createdByType; }
    public void setCreatedByType(String value) { createdByType = value; }

    public Long getCreatedById() { return createdById; }
    public void setCreatedById(Long value) { createdById = value; }

    public String getCreatedExecutionReference() { return createdExecutionReference; }
    public void setCreatedExecutionReference(String value) { createdExecutionReference = value; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }

    public String getUpdatedByType() { return updatedByType; }
    public void setUpdatedByType(String value) { updatedByType = value; }

    public Long getUpdatedById() { return updatedById; }
    public void setUpdatedById(Long value) { updatedById = value; }

    public String getUpdatedExecutionReference() { return updatedExecutionReference; }
    public void setUpdatedExecutionReference(String value) { updatedExecutionReference = value; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }

    @Override public String toString() { return "OAuthClientRegistrationEntity[REDACTED]"; }
}
