package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import java.time.Instant;

/** Scoped technical process/fact; audit origins are explicit, with no creator/modifier fabrication. */
@TableName(value = "file_parse_flow_attempt", autoResultMap = true)
public class FileParseFlowAttemptEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("flow_run_id")
    Long flowRunId;
    @TableField("node_id")
    Long nodeId;
    @TableField("attempt_no")
    Integer attemptNo;
    @TableField("owner_kind")
    String ownerKind;
    @TableField("owner_id")
    Long ownerId;
    @TableField("owner_generation")
    Long ownerGeneration;
    @TableField("flow_generation")
    Long flowGeneration;
    @TableField("parent_job_id")
    Long parentJobId;
    @TableField("job_id")
    Long jobId;
    @TableField("job_attempt")
    Integer jobAttempt;
    @TableField("stage_receipt_id")
    Long stageReceiptId;
    @TableField("root_supervision_generation")
    Long rootSupervisionGeneration;
    @TableField("root_supervision_attempt")
    Integer rootSupervisionAttempt;
    @TableField("execution_window_no")
    Integer executionWindowNo;
    @TableField("lease_token")
    String leaseToken;
    @TableField("lease_until")
    Instant leaseUntil;
    @TableField("deadline")
    Instant deadline;
    @TableField("input_digest")
    String inputDigest;
    @TableField("tool_digest")
    String toolDigest;
    @TableField("outcome")
    String outcome;
    @TableField("native_ref_kind")
    String nativeRefKind;
    @TableField("native_ref_id")
    Long nativeRefId;
    @TableField("native_use")
    String nativeUse;
    @TableField("native_slot")
    String nativeSlot;
    @TableField("target_binding_digest")
    String targetBindingDigest;
    @TableField(value = "output_payload", typeHandler = JsonbStringTypeHandler.class)
    String outputPayload;
    @TableField("output_ref")
    String outputRef;
    @TableField("output_digest")
    String outputDigest;
    @TableField("error_type")
    String errorType;
    @TableField("error_code")
    String errorCode;
    @TableField("reused_from_attempt_id")
    Long reusedFromAttemptId;
    @TableField("executed_by_type")
    String executedByType;
    @TableField("executed_by_id")
    Long executedById;
    @TableField("execution_ref")
    String executionRef;
    @TableField("started_at")
    Instant startedAt;
    @TableField("completed_at")
    Instant completedAt;
}
