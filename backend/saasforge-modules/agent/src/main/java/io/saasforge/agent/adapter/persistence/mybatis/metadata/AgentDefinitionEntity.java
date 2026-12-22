package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_definition")
public class AgentDefinitionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("agent_code")
    String agentCode;
    @TableField("agent_name")
    String agentName;
    @TableField("description")
    String description;
    @TableField("status")
    String status;
    @TableField("last_release_no")
    Integer lastReleaseNo;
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
