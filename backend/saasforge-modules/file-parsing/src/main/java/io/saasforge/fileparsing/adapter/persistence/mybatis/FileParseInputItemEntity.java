package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "file_parse_input_item", autoResultMap = true)
public class FileParseInputItemEntity {
    @TableId(value = "input_item_id", type = IdType.ASSIGN_ID) Long inputItemId;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("request_id") Long requestId;
    @TableField("parent_input_item_id") Long parentInputItemId;
    @TableField("source_kind") String sourceKind;
    @TableField("file_code") String fileCode;
    @TableField("client_file_id") String clientFileId;
    @TableField("original_filename_safe") String originalFilenameSafe;
    @TableField("content_type") String contentType;
    @TableField("size_bytes") Long sizeBytes;
    @TableField("checksum_sha256") String checksumSha256;
    @TableField("member_path_safe") String memberPathSafe;
    @TableField("item_order") Integer itemOrder;
    @TableField("state") String state;
    @TableField(value = "safe_summary", typeHandler = JsonbStringTypeHandler.class) String safeSummary;
    @TableField("created_by_type") String createdByType;
    @TableField("created_by_id") Long createdById;
    @TableField("created_at") Instant createdAt;
}
