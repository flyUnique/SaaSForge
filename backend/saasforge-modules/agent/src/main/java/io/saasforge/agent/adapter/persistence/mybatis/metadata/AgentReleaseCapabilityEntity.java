package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_release_capability")
public class AgentReleaseCapabilityEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("agent_release_id")
    Long agentReleaseId;
    @TableField("capability_version_id")
    Long capabilityVersionId;
    @TableField("sort_no")
    Integer sortNo;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField(exist = false)
    String capabilityCode;
    @TableField(exist = false)
    Integer capabilityVersion;
    @TableField(exist = false)
    String riskLevel;
    @TableField(exist = false)
    String minimumApprovalMode;
}
