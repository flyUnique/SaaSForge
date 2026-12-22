package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "message_request", autoResultMap = true)
public class MessageRequestEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("request_source")
    String requestSource;
    @TableField("source_event_id")
    String sourceEventId;
    @TableField("source_event_type")
    String sourceEventType;
    @TableField("rule_id")
    Long ruleId;
    @TableField("message_type")
    String messageType;
    @TableField("biz_type")
    String bizType;
    @TableField("biz_id")
    String bizId;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField("status")
    String status;
    @TableField("retention_class")
    String retentionClass;
    @TableField("retention_until")
    Instant retentionUntil;
    @TableField("content_redacted_at")
    Instant contentRedactedAt;
    @TableField(value = "variable_snapshot", typeHandler = JsonbStringTypeHandler.class)
    String variableSnapshot;
    @TableField(value = "recipient_snapshot", typeHandler = JsonbStringTypeHandler.class)
    String recipientSnapshot;
    @TableField("trace_id")
    String traceId;
    @TableField("created_by_type")
    String createdByType;
    @TableField("created_by_id")
    Long createdById;
    @TableField("execution_reference")
    String executionReference;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
    @TableField(value = "rule_revision_id", updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    Long ruleRevisionId;
    @TableField(value = "mq_binding_code", updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    String mqBindingCode;
}
