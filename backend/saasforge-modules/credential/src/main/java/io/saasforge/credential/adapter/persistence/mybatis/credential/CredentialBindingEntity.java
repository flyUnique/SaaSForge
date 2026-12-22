package io.saasforge.credential.adapter.persistence.mybatis.credential;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "credential_binding", autoResultMap = true)
public class CredentialBindingEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField(value = "app_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long appId;
    @TableField(value = "tenant_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long tenantId;
    @TableField("owner_scope")
    private String ownerScope;
    @TableField("consumer_owner_scope")
    private String consumerOwnerScope;
    @TableField(value = "consumer_app_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long consumerAppId;
    @TableField(value = "consumer_tenant_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long consumerTenantId;
    @TableField("target_kind")
    private String targetKind;
    @TableField("target_identity")
    private String targetIdentity;
    @TableField(value = "consumer_policy_revision", insertStrategy = FieldStrategy.ALWAYS)
    private Long consumerPolicyRevision;
    @TableField(value = "security_configuration_digest", insertStrategy = FieldStrategy.ALWAYS)
    private String securityConfigurationDigest;
    @TableField(value = "fixed_material_version", insertStrategy = FieldStrategy.ALWAYS)
    private Long fixedMaterialVersion;
    @TableField("credential_id")
    private Long credentialId;
    @TableField("consumer_type")
    private String consumerType;
    @TableField("consumer_id")
    private Long consumerId;
    @TableField("use_purpose")
    private String usePurpose;
    @TableField(value = "target_origin", insertStrategy = FieldStrategy.ALWAYS)
    private String targetOrigin;
    @TableField("authentication_scheme")
    private String authenticationScheme;
    @TableField("policy_generation")
    private Long policyGeneration;
    @TableField("binding_generation")
    private Long bindingGeneration;
    @TableField("oauth_connection_id")
    private Long oauthConnectionId;
    @TableField(value = "allowed_scopes", typeHandler = JsonbStringTypeHandler.class)
    private String allowedScopes;
    @TableField("audience")
    private String audience;
    @TableField("status")
    private String status;
    @TableField("version_no")
    private Long versionNo;
    @TableField("bound_by_type")
    private String boundByType;
    @TableField("bound_by_id")
    private Long boundById;
    @TableField("bound_execution_reference")
    private String boundExecutionReference;
    @TableField("bound_at")
    private Instant boundAt;
    @TableField("unbound_by_type")
    private String unboundByType;
    @TableField("unbound_by_id")
    private Long unboundById;
    @TableField("unbound_execution_reference")
    private String unboundExecutionReference;
    @TableField("unbound_at")
    private Instant unboundAt;

    public Long getId() { return id; }
    public void setId(Long value) { id = value; }

    public Long getAppId() { return appId; }
    public void setAppId(Long value) { appId = value; }

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId = value; }

    public String getOwnerScope() { return ownerScope; }
    public void setOwnerScope(String value) { ownerScope = value; }

    public String getConsumerOwnerScope() { return consumerOwnerScope; }
    public void setConsumerOwnerScope(String value) { consumerOwnerScope = value; }

    public Long getConsumerAppId() { return consumerAppId; }
    public void setConsumerAppId(Long value) { consumerAppId = value; }

    public Long getConsumerTenantId() { return consumerTenantId; }
    public void setConsumerTenantId(Long value) { consumerTenantId = value; }

    public String getTargetKind() { return targetKind; }
    public void setTargetKind(String value) { targetKind = value; }

    public String getTargetIdentity() { return targetIdentity; }
    public void setTargetIdentity(String value) { targetIdentity = value; }

    public Long getConsumerPolicyRevision() { return consumerPolicyRevision; }
    public void setConsumerPolicyRevision(Long value) { consumerPolicyRevision = value; }

    public String getSecurityConfigurationDigest() { return securityConfigurationDigest; }
    public void setSecurityConfigurationDigest(String value) { securityConfigurationDigest = value; }

    public Long getFixedMaterialVersion() { return fixedMaterialVersion; }
    public void setFixedMaterialVersion(Long value) { fixedMaterialVersion = value; }

    public Long getCredentialId() { return credentialId; }
    public void setCredentialId(Long value) { credentialId = value; }

    public String getConsumerType() { return consumerType; }
    public void setConsumerType(String value) { consumerType = value; }

    public Long getConsumerId() { return consumerId; }
    public void setConsumerId(Long value) { consumerId = value; }

    public String getUsePurpose() { return usePurpose; }
    public void setUsePurpose(String value) { usePurpose = value; }

    public String getTargetOrigin() { return targetOrigin; }
    public void setTargetOrigin(String value) { targetOrigin = value; }

    public String getAuthenticationScheme() { return authenticationScheme; }
    public void setAuthenticationScheme(String value) { authenticationScheme = value; }

    public Long getPolicyGeneration() { return policyGeneration; }
    public void setPolicyGeneration(Long value) { policyGeneration = value; }

    public Long getBindingGeneration() { return bindingGeneration; }
    public void setBindingGeneration(Long value) { bindingGeneration = value; }

    public Long getOauthConnectionId() { return oauthConnectionId; }
    public void setOauthConnectionId(Long value) { oauthConnectionId = value; }

    public String getAllowedScopes() { return allowedScopes; }
    public void setAllowedScopes(String value) { allowedScopes = value; }

    public String getAudience() { return audience; }
    public void setAudience(String value) { audience = value; }

    public String getStatus() { return status; }
    public void setStatus(String value) { status = value; }

    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { versionNo = value; }

    public String getBoundByType() { return boundByType; }
    public void setBoundByType(String value) { boundByType = value; }

    public Long getBoundById() { return boundById; }
    public void setBoundById(Long value) { boundById = value; }

    public String getBoundExecutionReference() { return boundExecutionReference; }
    public void setBoundExecutionReference(String value) { boundExecutionReference = value; }

    public Instant getBoundAt() { return boundAt; }
    public void setBoundAt(Instant value) { boundAt = value; }

    public String getUnboundByType() { return unboundByType; }
    public void setUnboundByType(String value) { unboundByType = value; }

    public Long getUnboundById() { return unboundById; }
    public void setUnboundById(Long value) { unboundById = value; }

    public String getUnboundExecutionReference() { return unboundExecutionReference; }
    public void setUnboundExecutionReference(String value) { unboundExecutionReference = value; }

    public Instant getUnboundAt() { return unboundAt; }
    public void setUnboundAt(Instant value) { unboundAt = value; }
}
