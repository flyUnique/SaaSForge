package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "agent_release", autoResultMap = true)
public class AgentReleaseEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("definition_id")
    Long definitionId;
    @TableField("release_no")
    Integer releaseNo;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField("request_hash")
    String requestHash;
    @TableField("status")
    String status;
    @TableField(value = "content_payload", typeHandler = JsonbStringTypeHandler.class)
    String contentPayload;
    @TableField("content_hash")
    String contentHash;
    @TableField("validated_at")
    Instant validatedAt;
    @TableField("created_by")
    Long createdBy;
    @TableField("published_by")
    Long publishedBy;
    @TableField("published_at")
    Instant publishedAt;
    @TableField("retired_by")
    Long retiredBy;
    @TableField("retired_at")
    Instant retiredAt;
    @TableField("abandoned_by_type")
    String abandonedByType;
    @TableField("abandoned_by_id")
    Long abandonedById;
    @TableField("abandoned_at")
    Instant abandonedAt;
    @TableField("abandonment_reference")
    String abandonmentReference;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
    @TableField(exist = false)
    String capabilityBindingsJson;
    @TableField(exist = false)
    String skillBindingsJson;
    @TableField(exist = false)
    String dependencyDigest;
}
