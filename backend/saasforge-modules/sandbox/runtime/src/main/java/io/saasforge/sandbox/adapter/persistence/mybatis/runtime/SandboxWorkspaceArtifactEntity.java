package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("sandbox_workspace_artifact")
public class SandboxWorkspaceArtifactEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("sandbox_id")
    Long sandboxId;
    @TableField("operation_id")
    Long operationId;
    @TableField("role")
    String role;
    @TableField("workspace_path")
    String workspacePath;
    @TableField("file_code")
    String fileCode;
    @TableField("content_type")
    String contentType;
    @TableField("size_bytes")
    Long sizeBytes;
    @TableField("digest")
    String digest;
    @TableField("created_at")
    Instant createdAt;
    @TableField("version_no")
    Long versionNo;
}
