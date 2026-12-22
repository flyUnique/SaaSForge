package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "file_parse_profile_version", autoResultMap = true)
public class FileParseProfileVersionEntity {
    @TableField("published_display_name")
    String publishedDisplayName;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("profile_id")
    Long profileId;
    @TableField(exist = false)
    String profileCode;
    @TableField("version_no")
    Integer versionNo;
    @TableField("business_handler_code")
    String businessHandlerCode;
    @TableField("status")
    String status;
    @TableField(value = "input_policy", typeHandler = JsonbStringTypeHandler.class)
    String inputPolicy;
    @TableField(value = "stage_config", typeHandler = JsonbStringTypeHandler.class)
    String stageConfig;
    @TableField(value = "output_schema", typeHandler = JsonbStringTypeHandler.class)
    String outputSchema;
    @TableField(value = "quality_policy", typeHandler = JsonbStringTypeHandler.class)
    String qualityPolicy;
    @TableField(value = "review_policy", typeHandler = JsonbStringTypeHandler.class)
    String reviewPolicy;
    @TableField(value = "retention_policy", typeHandler = JsonbStringTypeHandler.class)
    String retentionPolicy;
    @TableField("content_hash")
    String contentHash;
    @TableField("created_at")
    Instant createdAt;
    @TableField("created_by_type")
    String createdByType;
    @TableField("created_by_id")
    Long createdById;
    @TableField("created_by_ref")
    String createdByRef;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("updated_by_type")
    String updatedByType;
    @TableField("updated_by_id")
    Long updatedById;
    @TableField("updated_by_ref")
    String updatedByRef;
    @TableField("published_at")
    Instant publishedAt;
    @TableField("published_by_type")
    String publishedByType;
    @TableField("published_by_id")
    Long publishedById;
    @TableField("published_by_ref")
    String publishedByRef;
    @Version
    @TableField("row_version_no")
    Long rowVersionNo;

    public Long getId() {
        return id;
    }

    public Long getAppId() {
        return appId;
    }

    public Long getProfileId() {
        return profileId;
    }

    public Integer getVersionNo() {
        return versionNo;
    }

    public String getStatus() {
        return status;
    }

    public String getContentHash() {
        return contentHash;
    }

    public String getStageConfig() {
        return stageConfig;
    }

    public String getOutputSchema() {
        return outputSchema;
    }
}
