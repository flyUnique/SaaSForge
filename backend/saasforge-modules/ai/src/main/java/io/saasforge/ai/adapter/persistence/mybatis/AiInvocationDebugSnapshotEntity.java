package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "ai_invocation_debug_snapshot", autoResultMap = true)
public class AiInvocationDebugSnapshotEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("tenant_id") Long tenantId;
    @TableField("invocation_id") Long invocationId;
    @TableField("request_digest") String requestDigest;
    @TableField(value = "snapshot_payload", typeHandler = JsonbStringTypeHandler.class) String snapshotPayload;
    @TableField("created_at") Instant createdAt;
}
