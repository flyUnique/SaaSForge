package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;

@TableName("file_parse_request")
public class FileParseRequestEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("profile_id")
    Long profileId;
    @TableField("profile_version_id")
    Long profileVersionId;
    @TableField("profile_code")
    String profileCode;
    @TableField("business_handler_code")
    String businessHandlerCode;
    @TableField("input_file_code")
    String inputFileCode;
    @TableField("input_digest")
    String inputDigest;
    @TableField("biz_type")
    String bizType;
    @TableField("biz_id")
    String bizId;
    @TableField("async_job_id")
    Long asyncJobId;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField("submission_mode")
    String submissionMode;
    @TableField("current_stage_code")
    String currentStageCode;
    @TableField("input_item_count")
    Integer inputItemCount;
    @TableField("artifact_count")
    Integer artifactCount;
    @TableField("group_count")
    Integer groupCount;
    @TableField("candidate_item_count")
    Integer candidateItemCount;
    @TableField("blocking_issue_count")
    Integer blockingIssueCount;
    @TableField("warning_issue_count")
    Integer warningIssueCount;
    @TableField("status")
    String status;
    @TableField("requested_by_type")
    String requestedByType;
    @TableField("requested_by_id")
    Long requestedById;
    @TableField("created_at")
    Instant createdAt;
    @TableField("candidate_ready_at")
    Instant candidateReadyAt;
    @TableField("terminal_at")
    Instant terminalAt;
    @TableField("active_checkpoint_id")
    Long activeCheckpointId;
    @TableField("detail_status_revealed")
    Boolean detailStatusRevealed;
    @Version
    @TableField("version_no")
    Long versionNo;

    public Long getId() {
        return id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public Long getSourceAppId() {
        return sourceAppId;
    }

    public String getProfileCode() {
        return profileCode;
    }

    public String getStatus() {
        return status;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Long getVersionNo() {
        return versionNo;
    }
}
