package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "sandbox_operation", autoResultMap = true)
public class SandboxOperationEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("sandbox_id")
    Long sandboxId;
    @TableField("operation_type")
    String operationType;
    @TableField("status")
    String status;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField(value = "request_json", typeHandler = JsonbStringTypeHandler.class)
    String requestJson;
    @TableField("request_digest")
    String requestDigest;
    @TableField(value = "requested_by_type", updateStrategy = FieldStrategy.NEVER)
    String requestedByType;
    @TableField(value = "requested_by_id", updateStrategy = FieldStrategy.NEVER)
    Long requestedById;
    @TableField(value = "request_execution_reference", updateStrategy = FieldStrategy.NEVER)
    String requestExecutionReference;
    @TableField(value = "request_reason", updateStrategy = FieldStrategy.NEVER)
    String requestReason;
    @TableField(value = "error_code", updateStrategy = FieldStrategy.ALWAYS)
    String errorCode;
    @TableField(value = "error_category", updateStrategy = FieldStrategy.ALWAYS)
    String errorCategory;
    @TableField(value = "error_message", updateStrategy = FieldStrategy.ALWAYS)
    String errorMessage;
    @TableField(value = "error_retryable", updateStrategy = FieldStrategy.ALWAYS)
    Boolean errorRetryable;
    @TableField("provider_receipt_id")
    String providerReceiptId;
    @TableField("provider_receipt_at")
    Instant providerReceiptAt;
    @TableField(value = "provider_effect_phase", updateStrategy = FieldStrategy.NEVER)
    String providerEffectPhase;
    @TableField(value = "provider_effect_reference_digest", updateStrategy = FieldStrategy.NEVER)
    String providerEffectReferenceDigest;
    @TableField(value = "provider_effect_version", updateStrategy = FieldStrategy.NEVER)
    Long providerEffectVersion;
    @TableField("fencing_token")
    Long fencingToken;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
