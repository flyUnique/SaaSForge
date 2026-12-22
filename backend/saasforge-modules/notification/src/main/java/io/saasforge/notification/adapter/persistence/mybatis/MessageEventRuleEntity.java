package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "message_event_rule", autoResultMap = true)
public class MessageEventRuleEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("rule_code")
    String ruleCode;
    @TableField("rule_name")
    String ruleName;
    @TableField("trigger_kind")
    String triggerKind;
    @TableField("trigger_code")
    String triggerCode;
    @TableField(value = "trigger_outcome", updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    String triggerOutcome;
    @TableField("trigger_schema_version")
    Integer triggerSchemaVersion;
    @TableField("status")
    String status;
    @TableField("priority")
    Integer priority;
    @TableField(value = "condition_payload", typeHandler = JsonbStringTypeHandler.class)
    String conditionPayload;
    @TableField(value = "recipient_strategy", typeHandler = JsonbStringTypeHandler.class)
    String recipientStrategy;
    @TableField(value = "template_bindings", typeHandler = JsonbStringTypeHandler.class)
    String templateBindings;
    @TableField(value = "context_enrichments", typeHandler = JsonbStringTypeHandler.class)
    String contextEnrichments;
    @TableField(value = "throttle_policy", typeHandler = JsonbStringTypeHandler.class)
    String throttlePolicy;
    @TableField(value = "idempotency_policy", typeHandler = JsonbStringTypeHandler.class)
    String idempotencyPolicy;
    @TableField(value = "biz_type", updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    String bizType;
    @TableField(value = "biz_id", updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    String bizId;
    @TableField("created_by")
    Long createdBy;
    @TableField("updated_by")
    Long updatedBy;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
    @TableField(value = "mq_binding_code", updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.ALWAYS)
    String mqBindingCode;
}
