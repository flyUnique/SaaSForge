package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "file_parse_result", autoResultMap = true)
public class FileParseResultEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("request_id")
    Long requestId;
    @TableField("profile_version_id")
    Long profileVersionId;
    @TableField("schema_version")
    String schemaVersion;
    @TableField("candidate_digest")
    String candidateDigest;
    @TableField("quality_score")
    Integer qualityScore;
    @TableField("candidate_count")
    Integer candidateCount;
    @TableField("issue_count")
    Integer issueCount;
    @TableField("blocking_issue_count")
    Integer blockingIssueCount;
    @TableField(value = "safe_summary", typeHandler = JsonbStringTypeHandler.class)
    String safeSummary;
    @TableField("created_at")
    Instant createdAt;
    public Long getTenantId() {
        return tenantId;
    }
}
