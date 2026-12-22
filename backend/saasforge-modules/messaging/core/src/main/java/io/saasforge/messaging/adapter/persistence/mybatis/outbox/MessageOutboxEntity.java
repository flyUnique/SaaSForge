package io.saasforge.messaging.adapter.persistence.mybatis.outbox;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "messaging_outbox_message", autoResultMap = true)
public class MessageOutboxEntity {

    @TableId(value = "outbox_id", type = IdType.ASSIGN_ID)
    private Long outboxId;
    @TableField("execution_scope")
    private String executionScope;
    @TableField("tenant_id")
    private Long tenantId;
    @TableField("source_app_id")
    private Long sourceAppId;
    @TableField("message_id")
    private String messageId;
    @TableField("message_key")
    private String messageKey;
    @TableField("channel_code")
    private String channelCode;
    @TableField("broker_type")
    private String brokerType;
    @TableField(value = "destination_payload", typeHandler = JsonbStringTypeHandler.class)
    private String destinationPayload;
    @TableField(value = "headers_payload", typeHandler = JsonbStringTypeHandler.class)
    private String headersPayload;
    @TableField(value = "payload", typeHandler = JsonbStringTypeHandler.class)
    private String payload;
    @TableField("status")
    private String status;
    @TableField("attempts")
    private int attempts;
    @TableField("max_attempts")
    private int maxAttempts;
    @TableField("next_run_at")
    private Instant nextRunAt;
    @TableField(value = "sent_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant sentAt;
    @TableField(value = "last_error", updateStrategy = FieldStrategy.ALWAYS)
    private String lastError;
    @TableField(value = "trace_id", updateStrategy = FieldStrategy.ALWAYS)
    private String traceId;
    @TableField("version_no")
    private long versionNo;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;

    @TableField("connection_id")
    private Long connectionId;
    @TableField("connection_revision_id")
    private Long connectionRevisionId;
    @TableField("binding_revision_id")
    private Long bindingRevisionId;
    @TableField("binding_scope")
    private String bindingScope;
    @TableField("binding_app_id")
    private Long bindingAppId;

    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long value) { connectionId=value; }
    public Long getConnectionRevisionId() { return connectionRevisionId; }
    public void setConnectionRevisionId(Long value) { connectionRevisionId=value; }
    public Long getBindingRevisionId() { return bindingRevisionId; }
    public void setBindingRevisionId(Long value) { bindingRevisionId=value; }
    public String getBindingScope() { return bindingScope; }
    public void setBindingScope(String value) { bindingScope=value; }
    public Long getBindingAppId() { return bindingAppId; }
    public void setBindingAppId(Long value) { bindingAppId=value; }

    @TableField("protocol_version")
    private Integer protocolVersion;
    public Integer getProtocolVersion() { return protocolVersion; }
    public void setProtocolVersion(Integer value) { protocolVersion=value; }

    public Long getOutboxId() { return outboxId; }
    public void setOutboxId(Long outboxId) { this.outboxId = outboxId; }
    public String getExecutionScope() { return executionScope; }
    public void setExecutionScope(String executionScope) { this.executionScope = executionScope; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long sourceAppId) { this.sourceAppId = sourceAppId; }
    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) { this.messageId = messageId; }
    public String getMessageKey() { return messageKey; }
    public void setMessageKey(String messageKey) { this.messageKey = messageKey; }
    public String getChannelCode() { return channelCode; }
    public void setChannelCode(String channelCode) { this.channelCode = channelCode; }
    public String getBrokerType() { return brokerType; }
    public void setBrokerType(String brokerType) { this.brokerType = brokerType; }
    public String getDestinationPayload() { return destinationPayload; }
    public void setDestinationPayload(String destinationPayload) { this.destinationPayload = destinationPayload; }
    public String getHeadersPayload() { return headersPayload; }
    public void setHeadersPayload(String headersPayload) { this.headersPayload = headersPayload; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }
    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
    public Instant getNextRunAt() { return nextRunAt; }
    public void setNextRunAt(Instant nextRunAt) { this.nextRunAt = nextRunAt; }
    public Instant getSentAt() { return sentAt; }
    public void setSentAt(Instant sentAt) { this.sentAt = sentAt; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public long getVersionNo() { return versionNo; }
    public void setVersionNo(long versionNo) { this.versionNo = versionNo; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
