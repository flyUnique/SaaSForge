package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "agent_draft", autoResultMap = true)
public class AgentDraftEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("definition_id")
    Long definitionId;
    @TableField("base_release_id")
    Long baseReleaseId;
    @TableField("content_payload")
    String contentPayload;
    @TableField("content_digest")
    String contentDigest;
    @TableField(value = "safe_summary", typeHandler = JsonbStringTypeHandler.class)
    String safeSummary;
    @TableField("materialized_release_id")
    Long materializedReleaseId;
    @TableField("materialized_draft_version_no")
    Long materializedDraftVersionNo;
    @TableField("materialized_content_hash")
    String materializedContentHash;
    @TableField("last_mutation_id")
    String lastMutationId;
    @TableField("last_mutation_request_hash")
    String lastMutationRequestHash;
    @TableField("created_by")
    Long createdBy;
    @TableField("updated_by")
    Long updatedBy;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
