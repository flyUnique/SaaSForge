package io.saasforge.messaging.adapter.persistence.mybatis.consume;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName(value = "messaging_consume_log", autoResultMap = true)
public class MessageConsumeLogEntity {

    @TableId(value = "consume_log_id", type = IdType.ASSIGN_ID)
    private Long consumeLogId;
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
    @TableField("consumer_code")
    private String consumerCode;
    @TableField("broker_type")
    private String brokerType;
    @TableField("status")
    private String status;
    @TableField("attempts")
    private int attempts;
    @TableField("first_consumed_at")
    private Instant firstConsumedAt;
    @TableField("last_consumed_at")
    private Instant lastConsumedAt;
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
    @TableField("subscription_id")
    private Long subscriptionId;
    @TableField("subscription_revision_id")
    private Long subscriptionRevisionId;
    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long value) { connectionId=value; }
    public Long getConnectionRevisionId() { return connectionRevisionId; }
    public void setConnectionRevisionId(Long value) { connectionRevisionId=value; }
    public Long getSubscriptionId() { return subscriptionId; }
    public void setSubscriptionId(Long value) { subscriptionId=value; }
    public Long getSubscriptionRevisionId() { return subscriptionRevisionId; }
    public void setSubscriptionRevisionId(Long value) { subscriptionRevisionId=value; }

    @TableField("protocol_version")
    private Integer protocolVersion;
    @TableField("binding_revision_id")
    private Long bindingRevisionId;
    @TableField("published_connection_revision_id")
    private Long publishedConnectionRevisionId;
    @TableField("frame_digest")
    private String frameDigest;
    public String getFrameDigest() { return frameDigest; }
    public void setFrameDigest(String value) { frameDigest=value; }
    public Integer getProtocolVersion() { return protocolVersion; }
    public void setProtocolVersion(Integer value) { protocolVersion=value; }
    public Long getBindingRevisionId() { return bindingRevisionId; }
    public void setBindingRevisionId(Long value) { bindingRevisionId=value; }
    public Long getPublishedConnectionRevisionId() { return publishedConnectionRevisionId; }
    public void setPublishedConnectionRevisionId(Long value) { publishedConnectionRevisionId=value; }

    public Long getConsumeLogId() { return consumeLogId; }
    public void setConsumeLogId(Long consumeLogId) { this.consumeLogId = consumeLogId; }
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
    public String getConsumerCode() { return consumerCode; }
    public void setConsumerCode(String consumerCode) { this.consumerCode = consumerCode; }
    public String getBrokerType() { return brokerType; }
    public void setBrokerType(String brokerType) { this.brokerType = brokerType; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }
    public Instant getFirstConsumedAt() { return firstConsumedAt; }
    public void setFirstConsumedAt(Instant firstConsumedAt) { this.firstConsumedAt = firstConsumedAt; }
    public Instant getLastConsumedAt() { return lastConsumedAt; }
    public void setLastConsumedAt(Instant lastConsumedAt) { this.lastConsumedAt = lastConsumedAt; }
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
