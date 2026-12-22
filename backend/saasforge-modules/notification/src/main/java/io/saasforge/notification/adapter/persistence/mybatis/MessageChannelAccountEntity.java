package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "message_channel_account", autoResultMap = true)
public class MessageChannelAccountEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("channel")
    String channel;
    @TableField("provider_code")
    String providerCode;
    @TableField("account_name")
    String accountName;
    @TableField("sender_name")
    String senderName;
    @TableField("sender_address")
    String senderAddress;
    @TableField("priority")
    Integer priority;
    @TableField("status")
    String status;
    @TableField(value = "config_payload", typeHandler = JsonbStringTypeHandler.class)
    String configPayload;
    @TableField("secret_ref")
    String secretRef;
    @TableField("credential_ciphertext")
    String credentialCiphertext;
    @TableField("credential_key_version")
    String credentialKeyVersion;
    @TableField("daily_quota")
    Integer dailyQuota;
    @TableField("monthly_quota")
    Integer monthlyQuota;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("http_endpoint_profile_id")
    Long httpEndpointProfileId;
    @TableField("callback_path")
    String callbackPath;
    @TableField("created_by")
    Long createdBy;
    @TableField("updated_by")
    Long updatedBy;
    @TableField("version_no")
    Long versionNo;
}
