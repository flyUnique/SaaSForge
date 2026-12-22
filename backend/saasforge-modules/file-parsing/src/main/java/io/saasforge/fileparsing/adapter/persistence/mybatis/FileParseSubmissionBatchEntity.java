package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;

@TableName("file_parse_submission_batch")
public class FileParseSubmissionBatchEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID) Long id;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("profile_code") String profileCode;
    @TableField("biz_type") String bizType;
    @TableField("biz_id") String bizId;
    @TableField("idempotency_key") String idempotencyKey;
    @TableField("request_digest") String requestDigest;
    @TableField("status") String status;
    @TableField("expected_item_count") Integer expectedItemCount;
    @TableField("accepted_item_count") Integer acceptedItemCount;
    @TableField("failed_item_count") Integer failedItemCount;
    @TableField("requested_by_type") String requestedByType;
    @TableField("requested_by_id") Long requestedById;
    @TableField("created_at") Instant createdAt;
    @TableField("updated_at") Instant updatedAt;
    @Version @TableField("version_no") Long versionNo;
}
