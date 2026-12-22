package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("file_parse_issue")
public class FileParseIssueEntity {
    @TableId(value = "issue_id", type = IdType.ASSIGN_ID) Long issueId;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("request_id") Long requestId;
    @TableField("stage_receipt_id") Long stageReceiptId;
    @TableField("group_id") Long groupId;
    @TableField("candidate_item_id") Long candidateItemId;
    @TableField("artifact_id") Long artifactId;
    @TableField("issue_code") String issueCode;
    @TableField("severity") String severity;
    @TableField("blocking") Boolean blocking;
    @TableField("retryable") Boolean retryable;
    @TableField("safe_message") String safeMessage;
    @TableField("private_detail_ref") String privateDetailRef;
    @TableField("raised_by_type") String raisedByType;
    @TableField("raised_by_id") Long raisedById;
    @TableField("raised_by_ref") String raisedByRef;
    @TableField("raised_at") Instant raisedAt;
}
