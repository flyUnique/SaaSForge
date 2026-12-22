package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "file_parse_checkpoint", autoResultMap = true)
public class FileParseCheckpointEntity {
    @TableId(value = "checkpoint_id", type = IdType.ASSIGN_ID) Long checkpointId;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("request_id") Long requestId;
    @TableField("async_job_id") Long asyncJobId;
    @TableField("stage_code") String stageCode;
    @TableField("stage_order") Integer stageOrder;
    @TableField("stage_attempt") Integer stageAttempt;
    @TableField("checkpoint_type") String checkpointType;
    @TableField("state") String state;
    @TableField(value = "checkpoint_payload", typeHandler = JsonbStringTypeHandler.class) String checkpointPayload;
    @TableField(value = "safe_summary", typeHandler = JsonbStringTypeHandler.class) String safeSummary;
    @Version @TableField("version_no") Long versionNo;
    @TableField("deadline_at") Instant deadlineAt;
    @TableField("created_by_type") String createdByType;
    @TableField("created_by_id") Long createdById;
    @TableField("created_by_ref") String createdByRef;
    @TableField("created_at") Instant createdAt;
    @TableField("resolved_by_type") String resolvedByType;
    @TableField("resolved_by_id") Long resolvedById;
    @TableField("resolved_by_ref") String resolvedByRef;
    @TableField("resolved_at") Instant resolvedAt;
}
