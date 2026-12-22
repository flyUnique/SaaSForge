package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "file_parse_stage_receipt", autoResultMap = true)
public class FileParseStageReceiptEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("request_id")
    Long requestId;
    @TableField("async_job_id")
    Long asyncJobId;
    @TableField("stage_code")
    String stageCode;
    @TableField("stage_order")
    Integer stageOrder;
    @TableField("processor_code")
    String processorCode;
    @TableField("processor_version")
    String processorVersion;
    @TableField("stage_attempt")
    Integer stageAttempt;
    @TableField("job_attempt")
    Integer jobAttempt;
    @TableField("stage_idempotency_key")
    String stageIdempotencyKey;
    @TableField("execution_target")
    String executionTarget;
    @TableField("invocation_code")
    String invocationCode;
    @TableField("status")
    String status;
    @TableField("input_digest")
    String inputDigest;
    @TableField("output_digest")
    String outputDigest;
    @TableField("request_generation")
    Long requestGeneration;
    @TableField(value = "output_payload", typeHandler = JsonbStringTypeHandler.class)
    String outputPayload;
    @TableField("output_payload_digest")
    String outputPayloadDigest;
    @TableField("output_schema_version")
    String outputSchemaVersion;
    @TableField(value = "output_safe_context", typeHandler = JsonbStringTypeHandler.class)
    String outputSafeContext;
    @TableField("output_redacted_at")
    Instant outputRedactedAt;
    @TableField(value = "input_artifact_refs", typeHandler = JsonbStringTypeHandler.class)
    String inputArtifactRefs;
    @TableField(value = "output_artifact_refs", typeHandler = JsonbStringTypeHandler.class)
    String outputArtifactRefs;
    @TableField(value = "safe_metrics", typeHandler = JsonbStringTypeHandler.class)
    String safeMetrics;
    @TableField("error_code")
    String errorCode;
    @TableField("retryable")
    Boolean retryable;
    @TableField("callback_deadline")
    Instant callbackDeadline;
    @TableField("created_at")
    Instant createdAt;
    @TableField("dispatched_at")
    Instant dispatchedAt;
    @TableField("completed_at")
    Instant completedAt;
    @Version
    @TableField("version_no")
    Long versionNo;

    public Long getTenantId() {
        return tenantId;
    }

    public Long getSourceAppId() {
        return sourceAppId;
    }
    @com.baomidou.mybatisplus.annotation.TableField("flow_run_id")
    Long flowRunId;
    @com.baomidou.mybatisplus.annotation.TableField("pending_flow_nodes")
    Boolean pendingFlowNodes;

}
