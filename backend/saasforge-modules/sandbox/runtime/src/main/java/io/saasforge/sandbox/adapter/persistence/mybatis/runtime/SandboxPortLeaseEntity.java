package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("sandbox_port_lease")
public class SandboxPortLeaseEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("sandbox_id")
    Long sandboxId;
    @TableField("operation_id")
    Long operationId;
    @TableField("provider_code")
    String providerCode;
    @TableField("provider_binding_digest")
    String providerBindingDigest;
    @TableField("provider_session_digest")
    String providerSessionDigest;
    @TableField("provider_session_version")
    Long providerSessionVersion;
    @TableField("lease_id")
    String leaseId;
    @TableField("target_payload")
    String targetPayload;
    @TableField("expires_at")
    Instant expiresAt;
    @TableField("revoked_at")
    Instant revokedAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
