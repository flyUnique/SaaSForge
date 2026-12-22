package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "agent_mcp_connection", autoResultMap = true)
public class AgentMcpConnectionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("connection_code")
    String connectionCode;
    @TableField("connection_name")
    String connectionName;
    @TableField("description")
    String description;
    @TableField("transport")
    String transport;
    @TableField("endpoint_uri")
    String endpointUri;
    @TableField("security_revision")
    Long securityRevision;
    @TableField(value = "egress_policy", typeHandler = JsonbStringTypeHandler.class)
    String egressPolicy;
    @TableField("status")
    String status;
    @TableField("created_by_type")
    String createdByType;
    @TableField("created_by_id")
    Long createdById;
    @TableField("updated_by_type")
    String updatedByType;
    @TableField("updated_by_id")
    Long updatedById;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
