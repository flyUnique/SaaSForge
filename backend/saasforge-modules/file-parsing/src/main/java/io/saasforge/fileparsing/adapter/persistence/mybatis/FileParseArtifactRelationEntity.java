package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("file_parse_artifact_relation")
public class FileParseArtifactRelationEntity {
    @TableId(value = "relation_id", type = IdType.ASSIGN_ID) Long relationId;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("request_id") Long requestId;
    @TableField("parent_artifact_id") Long parentArtifactId;
    @TableField("child_artifact_id") Long childArtifactId;
    @TableField("relation_type") String relationType;
    @TableField("relation_order") Integer relationOrder;
    @TableField("created_by_type") String createdByType;
    @TableField("created_by_id") Long createdById;
    @TableField("created_by_ref") String createdByRef;
    @TableField("created_at") Instant createdAt;
}
