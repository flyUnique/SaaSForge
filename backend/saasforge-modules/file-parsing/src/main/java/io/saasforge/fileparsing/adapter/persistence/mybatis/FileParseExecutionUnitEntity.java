package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import java.time.Instant;

/** Technical execution process; requesting and executing identities are distinct. */
@TableName(value = "file_parse_execution_unit", autoResultMap = true)
public class FileParseExecutionUnitEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID) Long id;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("request_id") Long requestId;
    @TableField("unit_code") String unitCode;
    @TableField("parent_unit_code") String parentUnitCode;
    @TableField("parent_attempt") Integer parentAttempt;
    @TableField("attempt_kind") String attemptKind;
    @TableField(value = "repair_source", typeHandler = JsonbStringTypeHandler.class) String repairSource;
    @TableField("group_id") Long groupId;
    @TableField("profile_version_id") Long profileVersionId;
    @TableField("business_handler_code") String businessHandlerCode;
    @TableField("processor_code") String processorCode;
    @TableField("processor_version") String processorVersion;
    @TableField("input_digest") String inputDigest;
    @TableField("plan_digest") String planDigest;
    @TableField(value = "plan_snapshot", typeHandler = JsonbStringTypeHandler.class) String planSnapshot;
    @TableField(value = "source_artifact_ids", typeHandler = JsonbStringTypeHandler.class) String sourceArtifactIds;
    @TableField("state") String state;
    @TableField("generation") Long generation;
    @TableField("attempt") Integer attempt;
    @TableField("lease_until") Instant leaseUntil;
    @TableField("next_run_at") Instant nextRunAt;
    @TableField("flow_run_id") Long flowRunId;
    @TableField("flow_supervision_generation") Long flowSupervisionGeneration;
    @TableField("flow_supervision_attempt") Integer flowSupervisionAttempt;
    @TableField("flow_execution_window_no") Integer flowExecutionWindowNo;
    @TableField("flow_deadline") Instant flowDeadline;
    @TableField(value = "result_payload", typeHandler = JsonbStringTypeHandler.class) String resultPayload;
    @TableField("result_digest") String resultDigest;
    @TableField(value = "created_artifact_ids", typeHandler = JsonbStringTypeHandler.class) String createdArtifactIds;
    @TableField("error_code") String errorCode;
    @TableField("retryable") Boolean retryable;
    @TableField("failure_kind") String failureKind;
    @TableField(value = "failure_evidence", typeHandler = JsonbStringTypeHandler.class) String failureEvidence;
    @TableField("failure_digest") String failureDigest;
    @TableField("requested_by_type") String requestedByType;
    @TableField("requested_by_id") Long requestedById;
    @TableField("executed_by_type") String executedByType;
    @TableField("executed_by_id") Long executedById;
    @TableField("execution_ref") String executionRef;
    @TableField("created_at") Instant createdAt;
    @TableField("updated_at") Instant updatedAt;
}
