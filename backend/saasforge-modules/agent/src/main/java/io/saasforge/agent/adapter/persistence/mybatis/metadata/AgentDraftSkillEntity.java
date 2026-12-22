package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("agent_draft_skill")
public class AgentDraftSkillEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("draft_id")
    Long draftId;
    @TableField("skill_release_id")
    Long skillReleaseId;
    @TableField("sort_no")
    Integer sortNo;
}
