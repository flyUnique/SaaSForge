package io.saasforge.verification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "verification_grant", autoResultMap = true)
public class VerificationGrantEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("grant_type")
    String grantType;
    @TableField("parent_grant_id")
    Long parentGrantId;
    @TableField("purpose")
    String purpose;
    @TableField("grant_code_hash")
    String grantCodeHash;
    @TableField(value = "scopes", typeHandler = JsonbStringTypeHandler.class)
    String scopes;
    @TableField("status")
    String status;
    @TableField("expires_at")
    Instant expiresAt;
    @TableField("used_at")
    Instant usedAt;
    @TableField("revoked_at")
    Instant revokedAt;
    @TableField("issued_by_type")
    String issuedByType;
    @TableField("issued_by_id")
    String issuedById;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
