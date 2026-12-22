package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "file_parse_candidate_item", autoResultMap = true)
public class FileParseCandidateItemEntity {
    @TableId(value = "candidate_item_id", type = IdType.ASSIGN_ID) Long candidateItemId;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("request_id") Long requestId;
    @TableField("profile_version_id") Long profileVersionId;
    @TableField("result_id") Long resultId;
    @TableField("group_id") Long groupId;
    @TableField("item_code") String itemCode;
    @TableField("schema_version") String schemaVersion;
    @TableField(value = "candidate_payload", typeHandler = JsonbStringTypeHandler.class) String candidatePayload;
    @TableField("candidate_digest") String candidateDigest;
    @TableField("quality_score") Integer qualityScore;
    @TableField("issue_count") Integer issueCount;
    @TableField("blocking_issue_count") Integer blockingIssueCount;
    @TableField("state") String state;
    @TableField(value = "safe_summary", typeHandler = JsonbStringTypeHandler.class) String safeSummary;
    @Version @TableField("version_no") Long versionNo;
    @TableField("created_by_type") String createdByType;
    @TableField("created_by_id") Long createdById;
    @TableField("created_by_ref") String createdByRef;
    @TableField("created_at") Instant createdAt;
    @TableField("updated_by_type") String updatedByType;
    @TableField("updated_by_id") Long updatedById;
    @TableField("updated_by_ref") String updatedByRef;
    @TableField("updated_at") Instant updatedAt;
    @TableField("redacted_at") Instant redactedAt;
}
