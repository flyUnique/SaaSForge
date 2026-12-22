package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

@TableName(value = "messaging_configuration_action", autoResultMap = true)
public class MessagingConfigurationActionEntity extends MessagingOwnedEntity {
    @TableField(value = "resource_kind", updateStrategy = FieldStrategy.ALWAYS)
    private String resourceKind;
    @TableField(value = "resource_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long resourceId;
    @TableField(value = "action", updateStrategy = FieldStrategy.ALWAYS)
    private String action;
    @TableField(value = "before_revision_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long beforeRevisionId;
    @TableField(value = "after_revision_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long afterRevisionId;
    @TableField(value = "actor_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long actorId;
    @TableField(value = "operation_app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long operationAppId;
    @TableField(value = "operation_tenant_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long operationTenantId;
    @TableField(value = "occurred_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant occurredAt;

    public String getResourceKind() { return resourceKind; }
    public void setResourceKind(String value) { resourceKind = value; }
    public Long getResourceId() { return resourceId; }
    public void setResourceId(Long value) { resourceId = value; }
    public String getAction() { return action; }
    public void setAction(String value) { action = value; }
    public Long getBeforeRevisionId() { return beforeRevisionId; }
    public void setBeforeRevisionId(Long value) { beforeRevisionId = value; }
    public Long getAfterRevisionId() { return afterRevisionId; }
    public void setAfterRevisionId(Long value) { afterRevisionId = value; }
    public Long getActorId() { return actorId; }
    public void setActorId(Long value) { actorId = value; }
    public Long getOperationAppId() { return operationAppId; }
    public void setOperationAppId(Long value) { operationAppId = value; }
    public Long getOperationTenantId() { return operationTenantId; }
    public void setOperationTenantId(Long value) { operationTenantId = value; }
    public Instant getOccurredAt() { return occurredAt; }
    public void setOccurredAt(Instant value) { occurredAt = value; }
}
