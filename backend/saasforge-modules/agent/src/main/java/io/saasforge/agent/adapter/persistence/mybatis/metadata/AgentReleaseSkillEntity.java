package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_release_skill")
public class AgentReleaseSkillEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("agent_release_id")
    Long agentReleaseId;
    @TableField("skill_release_id")
    Long skillReleaseId;
    @TableField("skill_code")
    String skillCode;
    @TableField("skill_release_no")
    Integer skillReleaseNo;
    @TableField("skill_content_hash")
    String skillContentHash;
    @TableField("sort_no")
    Integer sortNo;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
}
