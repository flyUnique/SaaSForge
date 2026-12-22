package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "agent_mcp_capability_snapshot", autoResultMap = true)
public class AgentMcpDiscoverySnapshotEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("connection_id")
    Long connectionId;
    @TableField("connection_version_no")
    Long connectionVersionNo;
    @TableField("credential_revision")
    String credentialRevision;
    @TableField("snapshot_no")
    Integer snapshotNo;
    @TableField("discovery_status")
    String discoveryStatus;
    @TableField(value = "tools_payload", typeHandler = JsonbStringTypeHandler.class)
    String toolsPayload;
    @TableField(value = "resources_payload", typeHandler = JsonbStringTypeHandler.class)
    String resourcesPayload;
    @TableField(value = "prompts_payload", typeHandler = JsonbStringTypeHandler.class)
    String promptsPayload;
    @TableField(value = "resource_templates_payload", typeHandler = JsonbStringTypeHandler.class)
    String resourceTemplatesPayload;
    @TableField("schema_digest")
    String schemaDigest;
    @TableField("failure_code")
    String failureCode;
    @TableField("failure_message")
    String failureMessage;
    @TableField("discovered_by_type")
    String discoveredByType;
    @TableField("discovered_by_id")
    Long discoveredById;
    @TableField("discovered_at")
    Instant discoveredAt;
}
