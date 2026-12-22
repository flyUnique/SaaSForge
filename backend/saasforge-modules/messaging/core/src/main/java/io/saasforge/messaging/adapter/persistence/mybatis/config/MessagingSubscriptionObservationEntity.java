package io.saasforge.messaging.adapter.persistence.mybatis.config;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
@TableName("messaging_subscription_observation")
public class MessagingSubscriptionObservationEntity extends MessagingOwnedEntity {
    @TableField("subscription_id") private Long subscriptionId;
    @TableField("subscription_revision_id") private Long subscriptionRevisionId;
    @TableField("execution_scope") private String executionScope;
    @TableField("tenant_id") private Long tenantId;
    @TableField("source_app_id") private Long sourceAppId;
    @TableField("node_ref") private String nodeRef;
    @TableField("boot_ref") private String bootRef;
    @TableField("worker_group") private String workerGroup;
    @TableField("state") private String state;
    @TableField("error_code") private String errorCode;
    @TableField("heartbeat_at") private java.time.Instant heartbeatAt;
    @TableField("observed_at") private java.time.Instant observedAt;
    public Long getSubscriptionId() { return subscriptionId; }
    public void setSubscriptionId(Long value) { subscriptionId=value; }
    public Long getSubscriptionRevisionId() { return subscriptionRevisionId; }
    public void setSubscriptionRevisionId(Long value) { subscriptionRevisionId=value; }
    public String getExecutionScope() { return executionScope; }
    public void setExecutionScope(String value) { executionScope=value; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId=value; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long value) { sourceAppId=value; }
    public String getNodeRef() { return nodeRef; }
    public void setNodeRef(String value) { nodeRef=value; }
    public String getBootRef() { return bootRef; }
    public void setBootRef(String value) { bootRef=value; }
    public String getWorkerGroup() { return workerGroup; }
    public void setWorkerGroup(String value) { workerGroup=value; }
    public String getState() { return state; }
    public void setState(String value) { state=value; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String value) { errorCode=value; }
    public java.time.Instant getHeartbeatAt() { return heartbeatAt; }
    public void setHeartbeatAt(java.time.Instant value) { heartbeatAt=value; }
    public java.time.Instant getObservedAt() { return observedAt; }
    public void setObservedAt(java.time.Instant value) { observedAt=value; }
}
