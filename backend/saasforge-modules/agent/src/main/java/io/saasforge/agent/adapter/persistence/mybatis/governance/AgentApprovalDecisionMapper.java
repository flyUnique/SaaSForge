package io.saasforge.agent.adapter.persistence.mybatis.governance;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AgentApprovalDecisionMapper extends BaseMapper<AgentApprovalDecisionEntity> {

    @Select("""
            select d.id,
                   d.tenant_id,
                   d.source_app_id,
                   d.approval_id,
                   d.decision_event_id,
                   d.slot_no,
                   d.decision,
                   d.decided_by_type,
                   d.decided_by_id,
                   d.decision_digest,
                   d.safe_reason,
                   d.created_at,
                   d.updated_at
            from agent_approval_decision d
            where d.tenant_id = #{tenantId}
              and d.source_app_id = #{sourceAppId}
              and d.decision_event_id = #{decisionEventId}
            """)
    @Results(id = "agentApprovalDecisionMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "approval_id", property = "approvalId"),
            @Result(column = "decision_event_id", property = "decisionEventId"),
            @Result(column = "slot_no", property = "slotNo"),
            @Result(column = "decision", property = "decision"),
            @Result(column = "decided_by_type", property = "decidedByType"),
            @Result(column = "decided_by_id", property = "decidedById"),
            @Result(column = "decision_digest", property = "decisionDigest"),
            @Result(column = "safe_reason", property = "safeReason"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    AgentApprovalDecisionEntity selectByEventId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("decisionEventId") String decisionEventId
    );

    @Select("""
            select d.id,
                   d.tenant_id,
                   d.source_app_id,
                   d.approval_id,
                   d.decision_event_id,
                   d.slot_no,
                   d.decision,
                   d.decided_by_type,
                   d.decided_by_id,
                   d.decision_digest,
                   d.safe_reason,
                   d.created_at,
                   d.updated_at
            from agent_approval_decision d
            where d.tenant_id = #{tenantId}
              and d.source_app_id = #{sourceAppId}
              and d.approval_id = #{approvalId}
            order by d.slot_no asc, d.id asc
            """)
    @ResultMap("agentApprovalDecisionMap")
    List<AgentApprovalDecisionEntity> selectByApprovalId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("approvalId") Long approvalId
    );
}
