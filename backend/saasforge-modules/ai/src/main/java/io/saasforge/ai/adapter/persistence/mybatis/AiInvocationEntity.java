package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

/** Updates carry a complete domain snapshot; lifecycle nulls must clear old leases and stored payloads. */
@TableName(value = "ai_invocation", autoResultMap = true)
public class AiInvocationEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField(value = "async_job_id", updateStrategy = FieldStrategy.ALWAYS)
    Long asyncJobId;
    @TableField("invocation_type")
    String invocationType;
    @TableField("use_case_code")
    String useCaseCode;
    @TableField("biz_type")
    String bizType;
    @TableField("biz_id")
    String bizId;
    @TableField("template_version")
    Integer templateVersion;
    @TableField("provider_code")
    String providerCode;
    @TableField("model_name")
    String modelName;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField("status")
    String status;
    @TableField("attempt_count")
    int attemptCount;
    @TableField(value = "lease_expires_at", updateStrategy = FieldStrategy.ALWAYS)
    Instant leaseExpiresAt;
    @TableField(value = "next_attempt_at", updateStrategy = FieldStrategy.ALWAYS)
    Instant nextAttemptAt;
    @TableField(value = "last_attempt_at", updateStrategy = FieldStrategy.ALWAYS)
    Instant lastAttemptAt;
    @TableField(value = "request_payload", updateStrategy = FieldStrategy.ALWAYS)
    String requestPayload;
    @TableField(value = "request_digest", updateStrategy = FieldStrategy.ALWAYS)
    String requestDigest;
    @TableField(value = "request_redacted_at", updateStrategy = FieldStrategy.ALWAYS)
    Instant requestRedactedAt;
    @TableField(value = "response_payload", updateStrategy = FieldStrategy.ALWAYS)
    String responsePayload;
    @TableField(value = "response_digest", updateStrategy = FieldStrategy.ALWAYS)
    String responseDigest;
    @TableField(value = "response_redacted_at", updateStrategy = FieldStrategy.ALWAYS)
    Instant responseRedactedAt;
    @TableField(value = "result_summary_payload", typeHandler = JsonbStringTypeHandler.class)
    String resultSummaryPayload;
    @TableField(value = "provider_request_id", updateStrategy = FieldStrategy.ALWAYS)
    String providerRequestId;
    @TableField(value = "provider_error_code", updateStrategy = FieldStrategy.ALWAYS)
    String providerErrorCode;
    @TableField(value = "retention_expires_at", updateStrategy = FieldStrategy.ALWAYS)
    Instant retentionExpiresAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField(value = "completed_at", updateStrategy = FieldStrategy.ALWAYS)
    Instant completedAt;
    @TableField("updated_at")
    Instant updatedAt;
    @Version
    @TableField("version_no")
    Long versionNo;

    public Long getId() {
        return id;
    }

    public Long getSourceAppId() {
        return sourceAppId;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public Long getAsyncJobId() {
        return asyncJobId;
    }

    public String getInvocationType() {
        return invocationType;
    }

    public String getUseCaseCode() {
        return useCaseCode;
    }

    public String getBizType() {
        return bizType;
    }

    public String getBizId() {
        return bizId;
    }

    public Integer getTemplateVersion() {
        return templateVersion;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public String getModelName() {
        return modelName;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getStatus() {
        return status;
    }

    public String getRequestPayload() {
        return requestPayload;
    }

    public String getRequestDigest() {
        return requestDigest;
    }

    public Instant getRequestRedactedAt() {
        return requestRedactedAt;
    }

    public String getResultSummaryPayload() {
        return resultSummaryPayload;
    }

    public Instant getRetentionExpiresAt() {
        return retentionExpiresAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @TableField("expired_reclaim_allowed")
    boolean expiredReclaimAllowed = true;

    public boolean isExpiredReclaimAllowed() { return expiredReclaimAllowed; }

    public Long getVersionNo() {
        return versionNo;
    }
}
