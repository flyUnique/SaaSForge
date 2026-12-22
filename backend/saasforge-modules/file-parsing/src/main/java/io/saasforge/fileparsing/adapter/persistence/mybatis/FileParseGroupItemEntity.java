package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("file_parse_group_item")
public class FileParseGroupItemEntity {
    @TableId(value = "group_item_id", type = IdType.ASSIGN_ID) Long groupItemId;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("request_id") Long requestId;
    @TableField("group_id") Long groupId;
    @TableField("artifact_id") Long artifactId;
    @TableField("item_order") Integer itemOrder;
    @TableField("role_in_group") String roleInGroup;
    @TableField("bound_by_type") String boundByType;
    @TableField("bound_by_id") Long boundById;
    @TableField("bound_by_ref") String boundByRef;
    @TableField("bound_at") Instant boundAt;
}
