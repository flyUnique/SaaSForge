package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.math.BigDecimal;
import java.time.Instant;

@TableName(value = "file_parse_group", autoResultMap = true)
public class FileParseGroupEntity {
    @TableId(value = "group_id", type = IdType.ASSIGN_ID) Long groupId;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("request_id") Long requestId;
    @TableField("group_code") String groupCode;
    @TableField("group_type") String groupType;
    @TableField("group_order") Integer groupOrder;
    @TableField("state") String state;
    @TableField("confidence") BigDecimal confidence;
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
}
