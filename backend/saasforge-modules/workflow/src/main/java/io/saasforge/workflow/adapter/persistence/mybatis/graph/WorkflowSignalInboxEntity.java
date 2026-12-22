package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "workflow_signal_inbox", autoResultMap = true)
public class WorkflowSignalInboxEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("source_app_id")
    private Long sourceAppId;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("signal_type")
    private String signalType;

    @TableField("correlation_key")
    private String correlationKey;

    @TableField("message_id")
    private String messageId;

    @TableField(value = "payload", typeHandler = JsonbStringTypeHandler.class)
    private String payload;

    @TableField("occurred_at")
    private Instant occurredAt;

    @TableField("received_at")
    private Instant receivedAt;

    @TableField("owned_subscription_id")
    private Long ownedSubscriptionId;

    public Long getOwnedSubscriptionId() { return ownedSubscriptionId; }

    public void setOwnedSubscriptionId(Long ownedSubscriptionId) { this.ownedSubscriptionId = ownedSubscriptionId; }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getSourceAppId() {
        return sourceAppId;
    }

    public void setSourceAppId(Long sourceAppId) {
        this.sourceAppId = sourceAppId;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getSignalType() {
        return signalType;
    }

    public void setSignalType(String signalType) {
        this.signalType = signalType;
    }

    public String getCorrelationKey() {
        return correlationKey;
    }

    public void setCorrelationKey(String correlationKey) {
        this.correlationKey = correlationKey;
    }

    public String getMessageId() {
        return messageId;
    }

    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(Instant occurredAt) {
        this.occurredAt = occurredAt;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }

    public void setReceivedAt(Instant receivedAt) {
        this.receivedAt = receivedAt;
    }
}
