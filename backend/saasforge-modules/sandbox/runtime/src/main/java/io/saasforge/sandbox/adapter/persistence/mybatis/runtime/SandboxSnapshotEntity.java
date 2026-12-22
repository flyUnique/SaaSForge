package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("sandbox_snapshot")
public class SandboxSnapshotEntity {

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
    @TableField("name")
    String name;
    @TableField("provider_snapshot_id")
    String providerSnapshotId;
    @TableField("digest")
    String digest;
    @TableField("status")
    String status;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
