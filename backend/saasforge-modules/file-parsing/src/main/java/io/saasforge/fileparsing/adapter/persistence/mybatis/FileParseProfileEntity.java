package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;

import java.time.Instant;

@TableName("file_parse_profile")
public class FileParseProfileEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("profile_code")
    String profileCode;
    @TableField("display_name")
    String displayName;
    @TableField("business_handler_code")
    String businessHandlerCode;
    @TableField("current_version_id")
    Long currentVersionId;
    @TableField("status")
    String status;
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
    @Version
    @TableField("row_version_no")
    Long rowVersionNo;

    public Long getId() {
        return id;
    }

    public Long getAppId() {
        return appId;
    }

    public String getProfileCode() {
        return profileCode;
    }

    public String getBusinessHandlerCode() {
        return businessHandlerCode;
    }
}
