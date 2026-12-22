package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_skill_release_skill")
public class AgentSkillReleaseSkillEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("skill_release_id")
    Long skillReleaseId;
    @TableField("dependency_release_id")
    Long dependencyReleaseId;
    @TableField("dependency_skill_code")
    String dependencySkillCode;
    @TableField("dependency_release_no")
    Integer dependencyReleaseNo;
    @TableField("sort_no")
    Integer sortNo;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
}
