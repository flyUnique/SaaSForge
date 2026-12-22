package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;

@TableName("file_parse_submission_item")
public class FileParseSubmissionItemEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID) Long id;
    @TableField("batch_id") Long batchId;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("item_order") Integer itemOrder;
    @TableField("source_item_order") Integer sourceItemOrder;
    @TableField("client_file_id") String clientFileId;
    @TableField("source_client_file_id") String sourceClientFileId;
    @TableField("source_file_code") String sourceFileCode;
    @TableField("safe_filename") String safeFilename;
    @TableField("member_path_digest") String memberPathDigest;
    @TableField("content_type") String contentType;
    @TableField("size_bytes") Long sizeBytes;
    @TableField("checksum_sha256") String checksumSha256;
    @TableField("biz_role") String bizRole;
    @TableField("request_group_key") String requestGroupKey;
    @TableField("status") String status;
    @TableField("file_code") String fileCode;
    @TableField("request_id") Long requestId;
    @TableField("async_job_id") Long asyncJobId;
    @TableField("error_code") String errorCode;
    @TableField("error_summary") String errorSummary;
    @TableField("attempt_no") Integer attemptNo;
    @TableField("created_at") Instant createdAt;
    @TableField("updated_at") Instant updatedAt;
    @Version @TableField("version_no") Long versionNo;
}
