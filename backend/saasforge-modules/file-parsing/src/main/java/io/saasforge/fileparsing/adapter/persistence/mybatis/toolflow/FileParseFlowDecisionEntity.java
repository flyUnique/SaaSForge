package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import java.time.Instant;

/** Scoped technical process/fact; audit origins are explicit, with no creator/modifier fabrication. */
@TableName(value = "file_parse_flow_decision", autoResultMap = true)
public class FileParseFlowDecisionEntity {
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
    @TableField("attempt_id")
    Long attemptId;
    @TableField("flow_generation")
    Long flowGeneration;
    @TableField("decision_type")
    String decisionType;
    @TableField("decision_slot")
    String decisionSlot;
    @TableField("selected_code")
    String selectedCode;
    @TableField("input_digest")
    String inputDigest;
    @TableField("rule_digest")
    String ruleDigest;
    @TableField("evidence_digest")
    String evidenceDigest;
    @TableField(value = "evidence", typeHandler = JsonbStringTypeHandler.class)
    String evidence;
    @TableField("original_attempt_id")
    Long originalAttemptId;
    @TableField("reuse_source_decision_id")
    Long reuseSourceDecisionId;
    @TableField("recognition_path_digest")
    String recognitionPathDigest;
    @TableField("occurred_at")
    Instant occurredAt;
    @TableField("execution_ref")
    String executionRef;
}
