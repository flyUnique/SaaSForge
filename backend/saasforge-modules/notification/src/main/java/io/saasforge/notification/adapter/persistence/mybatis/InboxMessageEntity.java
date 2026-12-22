package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "inbox_message", autoResultMap = true)
public class InboxMessageEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("delivery_id")
    Long deliveryId;
    @TableField("recipient_type")
    String recipientType;
    @TableField("recipient_id")
    String recipientId;
    @TableField("title")
    String title;
    @TableField("content")
    String content;
    @TableField("content_format")
    String contentFormat;
    @TableField("biz_type")
    String bizType;
    @TableField("biz_id")
    String bizId;
    @TableField(value = "action_payload", typeHandler = JsonbStringTypeHandler.class)
    String actionPayload;
    @TableField("status")
    String status;
    @TableField("read_at")
    Instant readAt;
    @TableField("archived_at")
    Instant archivedAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;

    public String getStatus() {
        return status;
    }
}
