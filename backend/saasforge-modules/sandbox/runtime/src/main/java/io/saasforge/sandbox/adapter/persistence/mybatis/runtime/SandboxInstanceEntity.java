package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "sandbox_instance", autoResultMap = true)
public class SandboxInstanceEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("owner_type")
    String ownerType;
    @TableField("owner_ref")
    String ownerRef;
    @TableField("template_code")
    String templateCode;
    @TableField("template_version")
    Integer templateVersion;
    @TableField("template_digest")
    String templateDigest;
    @TableField("profile_code")
    String profileCode;
    @TableField("profile_version")
    Integer profileVersion;
    @TableField("profile_digest")
    String profileDigest;
    @TableField("provider_code")
    String providerCode;
    @TableField("protocol_version")
    String protocolVersion;
    @TableField("provider_route_digest")
    String providerRouteDigest;
    @TableField(value = "provider_route_snapshot", typeHandler = JsonbStringTypeHandler.class)
    String providerRouteSnapshot;
    @TableField("provider_binding_format")
    String providerBindingFormat;
    @TableField("provider_binding_payload")
    String providerBindingPayload;
    @TableField("provider_binding_digest")
    String providerBindingDigest;
    @TableField("provider_binding_prepared_at")
    Instant providerBindingPreparedAt;
    @TableField("provider_scope_tag")
    String providerScopeTag;
    @TableField("provider_instance_reference")
    String providerInstanceReference;
    @TableField("provider_instance_reference_digest")
    String providerInstanceReferenceDigest;
    @TableField(value = "provider_session_format", updateStrategy = FieldStrategy.NEVER)
    String providerSessionFormat;
    @TableField(value = "provider_session_digest", updateStrategy = FieldStrategy.NEVER)
    String providerSessionDigest;
    @TableField(value = "provider_session_payload", updateStrategy = FieldStrategy.NEVER)
    String providerSessionPayload;
    @TableField(value = "provider_session_version", updateStrategy = FieldStrategy.NEVER)
    Long providerSessionVersion;
    @TableField(value = "provider_session_fencing_token", updateStrategy = FieldStrategy.NEVER)
    Long providerSessionFencingToken;
    @TableField(value = "provider_session_expires_at", updateStrategy = FieldStrategy.ALWAYS)
    Instant providerSessionExpiresAt;
    @TableField("status")
    String status;
    @TableField(value = "rotation_return_status", updateStrategy = FieldStrategy.ALWAYS)
    String rotationReturnStatus;
    @TableField("fencing_token")
    Long fencingToken;
    @TableField("expires_at")
    Instant expiresAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
