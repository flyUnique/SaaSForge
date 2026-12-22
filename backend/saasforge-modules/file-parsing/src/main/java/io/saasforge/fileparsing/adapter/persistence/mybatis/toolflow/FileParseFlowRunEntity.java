package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import java.time.Instant;

/** Scoped technical process/fact; audit origins are explicit, with no creator/modifier fabrication. */
@TableName(value = "file_parse_flow_run", autoResultMap = true)
public class FileParseFlowRunEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("owner_kind")
    String ownerKind;
    @TableField("owner_id")
    Long ownerId;
    @TableField("production_request_id")
    Long productionRequestId;
    @TableField("projection_group_id")
    Long projectionGroupId;
    @TableField("unit_id")
    Long unitId;
    @TableField("original_root_unit_id")
    Long originalRootUnitId;
    @TableField("debug_run_id")
    Long debugRunId;
    @TableField("run_case_id")
    Long runCaseId;
    @TableField("owning_stage_code")
    String owningStageCode;
    @TableField("tool_stage_code")
    String toolStageCode;
    @TableField("purpose")
    String purpose;
    @TableField("repair_round_code")
    String repairRoundCode;
    @TableField("repair_source_digest")
    String repairSourceDigest;
    @TableField("debug_side")
    String debugSide;
    @TableField("debug_root_code")
    String debugRootCode;
    @TableField("debug_side_plan_digest")
    String debugSidePlanDigest;
    @TableField("flow_slot")
    String flowSlot;
    @TableField("definition_kind")
    String definitionKind;
    @TableField("profile_version_id")
    Long profileVersionId;
    @TableField("debug_snapshot_ref")
    String debugSnapshotRef;
    @TableField("debug_snapshot_digest")
    String debugSnapshotDigest;
    @TableField("plan_digest")
    String planDigest;
    @TableField("input_digest")
    String inputDigest;
    @TableField(value = "plan_snapshot", typeHandler = JsonbStringTypeHandler.class)
    String planSnapshot;
    @TableField(value = "input_payload", typeHandler = JsonbStringTypeHandler.class)
    String inputPayload;
    @TableField("state")
    String state;
    @TableField("generation")
    Long generation;
    @TableField("owner_generation")
    Long ownerGeneration;
    @TableField("parent_job_id")
    Long parentJobId;
    @TableField("active_receipt_id")
    Long activeReceiptId;
    @TableField("execution_window_no")
    Integer executionWindowNo;
    @TableField("deadline")
    Instant deadline;
    @TableField("expression_evaluation_count")
    Integer expressionEvaluationCount;
    @TableField("dynamic_node_count")
    Integer dynamicNodeCount;
    @TableField("persisted_bytes")
    Long persistedBytes;
    @TableField("result_digest")
    String resultDigest;
    @TableField("safe_error_code")
    String safeErrorCode;
    @TableField("wait_reason")
    String waitReason;
    @TableField("requested_by_type")
    String requestedByType;
    @TableField("requested_by_id")
    Long requestedById;
    @TableField("requested_by_ref")
    String requestedByRef;
    @TableField("execution_ref")
    String executionRef;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
