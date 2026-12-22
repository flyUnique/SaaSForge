package io.saasforge.sharelink.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "resource_share_link", autoResultMap = true)
public class ResourceShareLinkEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("app_code")
    String appCode;
    @TableField("app_name")
    String appName;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("tenant_code")
    String tenantCode;
    @TableField("tenant_type")
    String tenantType;
    @TableField("tenant_name")
    String tenantName;
    @TableField("scenario")
    String scenario;
    @TableField("resource_type")
    String resourceType;
    @TableField("resource_code")
    String resourceCode;
    @TableField("resource_version_id")
    Long resourceVersionId;
    @TableField("resource_revision")
    Integer resourceRevision;
    @TableField("token_hash")
    String tokenHash;
    @TableField(value = "extension_payload", typeHandler = JsonbStringTypeHandler.class)
    String extensionPayload;
    @TableField("status")
    String status;
    @TableField("expires_at")
    Instant expiresAt;
    @TableField("created_by")
    Long createdBy;
    @TableField("revoked_by")
    Long revokedBy;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("revoked_at")
    Instant revokedAt;
    @Version
    @TableField("version_no")
    Long versionNo;
}
