package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "message_delivery", autoResultMap = true)
public class MessageDeliveryEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("request_id")
    Long requestId;
    @TableField("channel")
    String channel;
    @TableField("template_id")
    Long templateId;
    @TableField("template_code")
    String templateCode;
    @TableField("template_version")
    Integer templateVersion;
    @TableField("content_format")
    String contentFormat;
    @TableField("recipient_type")
    String recipientType;
    @TableField("recipient_id")
    String recipientId;
    @TableField("recipient_address_hash")
    String recipientAddressHash;
    @TableField("recipient_address_mask")
    String recipientAddressMask;
    @TableField("recipient_address_direct_allowed")
    Boolean recipientAddressDirectAllowed;
    @TableField("subject_snapshot")
    String subjectSnapshot;
    @TableField("body_snapshot")
    String bodySnapshot;
    @TableField(value = "channel_payload_snapshot", typeHandler = JsonbStringTypeHandler.class)
    String channelPayloadSnapshot;
    @TableField("status")
    String status;
    @TableField("priority")
    Integer priority;
    @TableField("scheduled_at")
    Instant scheduledAt;
    @TableField("next_retry_at")
    Instant nextRetryAt;
    @TableField("attempts")
    Integer attempts;
    @TableField("max_attempts")
    Integer maxAttempts;
    @TableField("provider_code")
    String providerCode;
    @TableField("channel_account_id")
    Long channelAccountId;
    @TableField("provider_message_id")
    String providerMessageId;
    @TableField("provider_status")
    String providerStatus;
    @TableField("provider_error_code")
    String providerErrorCode;
    @TableField("provider_error_message")
    String providerErrorMessage;
    @TableField("sent_at")
    Instant sentAt;
    @TableField("delivered_at")
    Instant deliveredAt;
    @TableField("failed_at")
    Instant failedAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
