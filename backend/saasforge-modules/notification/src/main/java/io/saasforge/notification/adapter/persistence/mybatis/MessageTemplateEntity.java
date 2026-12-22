package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "message_template", autoResultMap = true)
public class MessageTemplateEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("template_code")
    String templateCode;
    @TableField("template_name")
    String templateName;
    @TableField(value = "channels", typeHandler = JsonbStringTypeHandler.class)
    String channels;
    @TableField("message_type")
    String messageType;
    @TableField("content_format")
    String contentFormat;
    @TableField("language_tag")
    String languageTag;
    @TableField("version")
    Integer version;
    @TableField("status")
    String status;
    @TableField("subject_template")
    String subjectTemplate;
    @TableField("body_template")
    String bodyTemplate;
    @TableField("provider_template_id")
    String providerTemplateId;
    @TableField(value = "variables_schema", typeHandler = JsonbStringTypeHandler.class)
    String variablesSchema;
    @TableField(value = "config_payload", typeHandler = JsonbStringTypeHandler.class)
    String configPayload;
    @TableField("published_at")
    Instant publishedAt;
    @TableField("published_by")
    Long publishedBy;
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
}
