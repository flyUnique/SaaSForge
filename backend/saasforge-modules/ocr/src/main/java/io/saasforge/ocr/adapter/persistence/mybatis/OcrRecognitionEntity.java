package io.saasforge.ocr.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import java.time.Instant;

@TableName(value = "ocr_recognition", autoResultMap = true)
public class OcrRecognitionEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID) Long id;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("async_job_id") Long asyncJobId;
    @TableField("file_code") String fileCode;
    @TableField("source_type") String sourceType;
    @TableField("source_digest") String sourceDigest;
    @TableField(value = "source_payload", typeHandler = JsonbStringTypeHandler.class) String sourcePayload;
    @TableField("recognition_type") String recognitionType;
    @TableField("provider_code") String providerCode;
    @TableField(value = "execution_profile_payload", typeHandler = JsonbStringTypeHandler.class) String executionProfilePayload;
    @TableField("idempotency_key") String idempotencyKey;
    @TableField(value = "result_payload", typeHandler = JsonbStringTypeHandler.class) String resultPayload;
    @TableField(value = "result_summary_payload", typeHandler = JsonbStringTypeHandler.class) String resultSummaryPayload;
    @TableField("provider_request_id") String providerRequestId;
    @TableField("provider_error_code") String providerErrorCode;
    @TableField("created_at") Instant createdAt;
    @TableField("completed_at") Instant completedAt;
    @TableField("updated_at") Instant updatedAt;
    @Version @TableField("version_no") Long versionNo;

    public Long getId() { return id; }
    public Long getTenantId() { return tenantId; }
    public Long getSourceAppId() { return sourceAppId; }
    public Long getAsyncJobId() { return asyncJobId; }
    public String getIdempotencyKey() { return idempotencyKey; }
}
