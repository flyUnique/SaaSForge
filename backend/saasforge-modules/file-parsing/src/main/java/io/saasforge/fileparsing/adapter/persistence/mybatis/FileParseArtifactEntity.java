package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "file_parse_artifact", autoResultMap = true)
public class FileParseArtifactEntity {
    @TableId(value = "artifact_id", type = IdType.ASSIGN_ID) Long artifactId;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("request_id") Long requestId;
    @TableField("input_item_id") Long inputItemId;
    @TableField("stage_receipt_id") Long stageReceiptId;
    @TableField("artifact_role") String artifactRole;
    @TableField("file_code") String fileCode;
    @TableField("content_type") String contentType;
    @TableField("size_bytes") Long sizeBytes;
    @TableField("checksum_sha256") String checksumSha256;
    @TableField("page_index") Integer pageIndex;
    @TableField("page_label") String pageLabel;
    @TableField("width") Integer width;
    @TableField("height") Integer height;
    @TableField("groupable") Boolean groupable;
    @TableField("restricted") Boolean restricted;
    @TableField(value = "safe_summary", typeHandler = JsonbStringTypeHandler.class) String safeSummary;
    @TableField("produced_by_type") String producedByType;
    @TableField("produced_by_id") Long producedById;
    @TableField("produced_by_ref") String producedByRef;
    @TableField("created_at") Instant createdAt;
}
