package io.saasforge.agent.adapter.persistence.mybatis.governance;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface AgentUsageLedgerMapper extends BaseMapper<AgentUsageLedgerEntity> {

    @Insert("""
            insert into agent_usage_ledger (
                id, tenant_id, source_app_id, run_id, execution_purpose, reservation_id,
                run_step_id, tool_call_id, capability_version_id, ai_invocation_id,
                usage_code, budget_unit, amount, idempotency_key, safe_metadata,
                occurred_at, created_at, updated_at
            )
            select #{entity.id},
                   #{entity.tenantId},
                   #{entity.sourceAppId},
                   #{entity.runId},
                   run.execution_purpose,
                   reservation.id,
                   reservation.run_step_id,
                   reservation.tool_call_id,
                   tool.capability_version_id,
                   null,
                   #{entity.usageCode},
                   #{entity.budgetUnit},
                   #{entity.amount},
                   #{entity.idempotencyKey},
                   cast(#{entity.safeMetadata,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler} as jsonb),
                   #{entity.occurredAt},
                   #{entity.createdAt},
                   #{entity.updatedAt}
            from agent_budget_reservation reservation
            join agent_run run
              on run.id = reservation.run_id
             and run.tenant_id = reservation.tenant_id
             and run.source_app_id = reservation.source_app_id
            left join agent_tool_call tool
              on tool.id = reservation.tool_call_id
             and tool.tenant_id = reservation.tenant_id
             and tool.source_app_id = reservation.source_app_id
            where reservation.id = #{entity.reservationId}
              and reservation.tenant_id = #{entity.tenantId}
              and reservation.source_app_id = #{entity.sourceAppId}
              and reservation.run_id = #{entity.runId}
            """)
    int insertFromReservation(@Param("entity") AgentUsageLedgerEntity entity);

    @Select("""
            select u.id,
                   u.tenant_id,
                   u.source_app_id,
                   u.run_id,
                   u.execution_purpose,
                   u.reservation_id,
                   u.run_step_id,
                   u.tool_call_id,
                   u.capability_version_id,
                   u.ai_invocation_id,
                   u.usage_code,
                   u.budget_unit,
                   u.amount,
                   u.idempotency_key,
                   u.safe_metadata::text as safe_metadata,
                   u.occurred_at,
                   u.created_at,
                   u.updated_at
            from agent_usage_ledger u
            where u.tenant_id = #{tenantId}
              and u.source_app_id = #{sourceAppId}
              and u.run_id = #{runId}
              and u.id > #{afterIdExclusive}
            order by u.id asc
            limit #{limit}
            """)
    @Results(id = "agentUsageLedgerMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "run_id", property = "runId"),
            @Result(column = "execution_purpose", property = "executionPurpose"),
            @Result(column = "reservation_id", property = "reservationId"),
            @Result(column = "run_step_id", property = "runStepId"),
            @Result(column = "tool_call_id", property = "toolCallId"),
            @Result(column = "capability_version_id", property = "capabilityVersionId"),
            @Result(column = "ai_invocation_id", property = "aiInvocationId"),
            @Result(column = "usage_code", property = "usageCode"),
            @Result(column = "budget_unit", property = "budgetUnit"),
            @Result(column = "amount", property = "amount"),
            @Result(column = "idempotency_key", property = "idempotencyKey"),
            @Result(column = "safe_metadata", property = "safeMetadata", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "occurred_at", property = "occurredAt"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    List<AgentUsageLedgerEntity> selectByRunId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @Select("""
            <script>
            select release.definition_id,
                   tool.capability_code,
                   tool.capability_version,
                   usage.usage_code,
                   usage.budget_unit,
                   sum(usage.amount) as total_amount,
                   count(*) as entry_count
            from agent_usage_ledger usage
            join agent_run run
              on run.id = usage.run_id
             and run.tenant_id = usage.tenant_id
             and run.source_app_id = usage.source_app_id
            join agent_release release
              on release.id = run.agent_release_id
             and release.app_id = usage.source_app_id
            left join agent_tool_call tool
              on tool.id = usage.tool_call_id
             and tool.tenant_id = usage.tenant_id
             and tool.source_app_id = usage.source_app_id
            where usage.tenant_id = #{tenantId}
              and usage.source_app_id = #{sourceAppId}
              and usage.occurred_at &gt;= #{occurredFromInclusive}
              and usage.occurred_at &lt; #{occurredToExclusive}
            <if test="definitionId != null">
              and release.definition_id = #{definitionId}
            </if>
            <if test="capabilityCode != null">
              and tool.capability_code = #{capabilityCode}
              and tool.capability_version = #{capabilityVersion}
            </if>
            group by release.definition_id,
                     tool.capability_code,
                     tool.capability_version,
                     usage.usage_code,
                     usage.budget_unit
            order by release.definition_id asc,
                     tool.capability_code asc nulls last,
                     tool.capability_version asc nulls last,
                     usage.usage_code asc,
                     usage.budget_unit asc
            limit #{limit}
            </script>
            """)
    @Results(id = "agentUsageAggregateMap", value = {
            @Result(column = "definition_id", property = "definitionId"),
            @Result(column = "capability_code", property = "capabilityCode"),
            @Result(column = "capability_version", property = "capabilityVersion"),
            @Result(column = "usage_code", property = "usageCode"),
            @Result(column = "budget_unit", property = "budgetUnit"),
            @Result(column = "total_amount", property = "totalAmount"),
            @Result(column = "entry_count", property = "entryCount")
    })
    List<AgentUsageAggregateRowEntity> summarizeUsage(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("occurredFromInclusive") Instant occurredFromInclusive,
            @Param("occurredToExclusive") Instant occurredToExclusive,
            @Param("definitionId") Long definitionId,
            @Param("capabilityCode") String capabilityCode,
            @Param("capabilityVersion") Integer capabilityVersion,
            @Param("limit") int limit
    );
}
