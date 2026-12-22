package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

/** Scoped technical process/fact; audit origins are explicit, with no creator/modifier fabrication. */
@TableName(value = "file_parse_flow_dependency", autoResultMap = true)
public class FileParseFlowDependencyEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("flow_run_id")
    Long flowRunId;
    @TableField("attempt_id")
    Long attemptId;
    @TableField("reference_kind")
    String referenceKind;
    @TableField("reference_id")
    Long referenceId;
    @TableField("reference_role")
    String referenceRole;
    @TableField("content_digest")
    String contentDigest;
    @TableField("bound_at")
    Instant boundAt;
    @TableField("execution_ref")
    String executionRef;
}
