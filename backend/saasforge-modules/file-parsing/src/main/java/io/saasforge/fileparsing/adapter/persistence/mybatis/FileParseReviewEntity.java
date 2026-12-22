package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "file_parse_review", autoResultMap = true)
public class FileParseReviewEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("request_id")
    Long requestId;
    @TableField("candidate_item_id")
    Long candidateItemId;
    @TableField("profile_version_id")
    Long profileVersionId;
    @TableField("decision")
    String decision;
    @TableField("reviewer_id")
    Long reviewerId;
    @TableField(value = "reviewed_candidate", typeHandler = JsonbStringTypeHandler.class)
    String reviewedCandidate;
    @TableField("reviewed_candidate_digest")
    String reviewedCandidateDigest;
    @TableField(value = "changed_field_names", typeHandler = JsonbStringTypeHandler.class)
    String changedFieldNames;
    @TableField("reason_code")
    String reasonCode;
    @TableField("reason")
    String reason;
    @TableField("business_result_type")
    String businessResultType;
    @TableField("business_result_id")
    String businessResultId;
    @TableField("business_result_code")
    String businessResultCode;
    @TableField("reviewed_at")
    Instant reviewedAt;
    @TableField("redacted_at")
    Instant redactedAt;

    public Long getTenantId() {
        return tenantId;
    }
}
