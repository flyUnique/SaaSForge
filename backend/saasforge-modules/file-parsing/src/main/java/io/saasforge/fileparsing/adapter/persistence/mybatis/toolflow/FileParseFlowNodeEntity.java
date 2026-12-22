package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

/** Scoped technical process/fact; audit origins are explicit, with no creator/modifier fabrication. */
@TableName(value = "file_parse_flow_node", autoResultMap = true)
public class FileParseFlowNodeEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("flow_run_id")
    Long flowRunId;
    @TableField("node_path")
    String nodePath;
    @TableField("instance_key")
    String instanceKey;
    @TableField("parent_node_id")
    Long parentNodeId;
    @TableField("item_key")
    String itemKey;
    @TableField("item_order")
    Integer itemOrder;
    @TableField("kind")
    String kind;
    @TableField("state")
    String state;
    @TableField("current_attempt")
    Integer currentAttempt;
    @TableField("activation_no")
    Integer activationNo;
    @TableField("current_job_id")
    Long currentJobId;
    @TableField("accepted_attempt_id")
    Long acceptedAttemptId;
    @TableField("reuse_decision_id")
    Long reuseDecisionId;
    @TableField("result_digest")
    String resultDigest;
    @TableField("next_run_at")
    Instant nextRunAt;
    @TableField("error_type")
    String errorType;
    @TableField("error_code")
    String errorCode;
    @TableField("execution_ref")
    String executionRef;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
