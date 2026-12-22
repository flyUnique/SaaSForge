package io.saasforge.todo.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "todo_item", autoResultMap = true)
public class TodoItemEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("title")
    String title;
    @TableField("summary")
    String summary;
    @TableField("status")
    String status;
    @TableField("priority")
    String priority;
    @TableField("assignee_type")
    String assigneeType;
    @TableField("assignee_id")
    Long assigneeId;
    @TableField("assignee_code")
    String assigneeCode;
    @TableField("biz_type")
    String bizType;
    @TableField("biz_id")
    String bizId;
    @TableField("source_event_type")
    String sourceEventType;
    @TableField("source_event_id")
    String sourceEventId;
    @TableField("rule_code")
    String ruleCode;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField("read_at")
    Instant readAt;
    @TableField("opened_at")
    Instant openedAt;
    @TableField("closed_at")
    Instant closedAt;
    @TableField("closed_by_type")
    String closedByType;
    @TableField("closed_by_id")
    Long closedById;
    @TableField("closed_execution_reference")
    String closedExecutionReference;
    @TableField("close_reason")
    String closeReason;
    @TableField(value = "action_payload", typeHandler = JsonbStringTypeHandler.class)
    String actionPayload;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @Version
    @TableField("version_no")
    Long versionNo;
}
