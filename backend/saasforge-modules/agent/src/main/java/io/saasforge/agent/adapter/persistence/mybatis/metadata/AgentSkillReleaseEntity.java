package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "agent_skill_release", autoResultMap = true)
public class AgentSkillReleaseEntity {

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
    @TableField("created_by_type")
    String createdByType;
    @TableField("created_by_id")
    Long createdById;
    @TableField("published_by_type")
    String publishedByType;
    @TableField("published_by_id")
    Long publishedById;
    @TableField("published_at")
    Instant publishedAt;
    @TableField("retired_by_type")
    String retiredByType;
    @TableField("retired_by_id")
    Long retiredById;
    @TableField("retired_at")
    Instant retiredAt;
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
