package io.saasforge.credential.adapter.persistence.mybatis.credential;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("credential_action")
public class CredentialActionEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField(value = "owner_scope", insertStrategy = FieldStrategy.NOT_NULL)
    private String ownerScope;
    @TableField(value = "app_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long appId;
    @TableField(value = "tenant_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long tenantId;
    @TableField("credential_id")
    private Long credentialId;
    @TableField("action_type")
    private String actionType;
    @TableField("from_material_version")
    private Long fromMaterialVersion;
    @TableField("to_material_version")
    private Long toMaterialVersion;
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

    public String getOwnerScope() { return ownerScope; }
    public void setOwnerScope(String value) { ownerScope = value; }

    public Long getAppId() { return appId; }
    public void setAppId(Long value) { appId = value; }

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId = value; }

    public Long getCredentialId() { return credentialId; }
    public void setCredentialId(Long value) { credentialId = value; }

    public String getActionType() { return actionType; }
    public void setActionType(String value) { actionType = value; }

    public Long getFromMaterialVersion() { return fromMaterialVersion; }
    public void setFromMaterialVersion(Long value) { fromMaterialVersion = value; }

    public Long getToMaterialVersion() { return toMaterialVersion; }
    public void setToMaterialVersion(Long value) { toMaterialVersion = value; }

    public String getActorType() { return actorType; }
    public void setActorType(String value) { actorType = value; }

    public Long getActorId() { return actorId; }
    public void setActorId(Long value) { actorId = value; }

    public String getExecutionReference() { return executionReference; }
    public void setExecutionReference(String value) { executionReference = value; }

    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant value) { occurredAt = value; }
}
