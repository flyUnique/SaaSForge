package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_skill_definition")
public class AgentSkillDefinitionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("skill_code")
    String skillCode;
    @TableField("skill_name")
    String skillName;
    @TableField("description")
    String description;
    @TableField("status")
    String status;
    @TableField("last_release_no")
    Integer lastReleaseNo;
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
