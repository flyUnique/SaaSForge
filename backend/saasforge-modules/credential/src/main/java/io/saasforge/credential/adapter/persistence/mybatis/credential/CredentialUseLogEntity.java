package io.saasforge.credential.adapter.persistence.mybatis.credential;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName(value = "credential_use_log", autoResultMap = true)
public class CredentialUseLogEntity {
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
    @TableField("execution_scope")
    private String executionScope;
    @TableField(value = "source_app_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long sourceAppId;
    @TableField("execution_tenant_id")
    private Long executionTenantId;
    @TableField("credential_id")
    private Long credentialId;
    @TableField("material_version")
    private Long materialVersion;
    @TableField("binding_id")
    private Long bindingId;
    @TableField("binding_generation")
    private Long bindingGeneration;
    @TableField("permit_id")
    private Long permitId;
    @TableField("consumer_type")
    private String consumerType;
    @TableField("consumer_id")
    private Long consumerId;
    @TableField("admission_phase")
    private String admissionPhase;
    @TableField("outcome_code")
    private String outcomeCode;
    @TableField("actor_type")
    private String actorType;
    @TableField("actor_id")
    private Long actorId;
    @TableField("execution_reference")
    private String executionReference;
    @TableField("occurred_at")
    private Instant occurredAt;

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

    public String getExecutionScope() { return executionScope; }
    public void setExecutionScope(String value) { executionScope = value; }

    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long value) { sourceAppId = value; }

    public Long getExecutionTenantId() { return executionTenantId; }
    public void setExecutionTenantId(Long value) { executionTenantId = value; }

    public Long getCredentialId() { return credentialId; }
    public void setCredentialId(Long value) { credentialId = value; }

    public Long getMaterialVersion() { return materialVersion; }
    public void setMaterialVersion(Long value) { materialVersion = value; }

    public Long getBindingId() { return bindingId; }
    public void setBindingId(Long value) { bindingId = value; }

    public Long getBindingGeneration() { return bindingGeneration; }
    public void setBindingGeneration(Long value) { bindingGeneration = value; }

    public Long getPermitId() { return permitId; }
    public void setPermitId(Long value) { permitId = value; }

    public String getConsumerType() { return consumerType; }
    public void setConsumerType(String value) { consumerType = value; }

    public Long getConsumerId() { return consumerId; }
    public void setConsumerId(Long value) { consumerId = value; }

    public String getAdmissionPhase() { return admissionPhase; }
    public void setAdmissionPhase(String value) { admissionPhase = value; }

    public String getOutcomeCode() { return outcomeCode; }
    public void setOutcomeCode(String value) { outcomeCode = value; }

    public String getActorType() { return actorType; }
    public void setActorType(String value) { actorType = value; }

    public Long getActorId() { return actorId; }
    public void setActorId(Long value) { actorId = value; }

    public String getExecutionReference() { return executionReference; }
    public void setExecutionReference(String value) { executionReference = value; }

    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant value) { occurredAt = value; }
}
