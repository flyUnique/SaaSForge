package io.saasforge.agent.adapter.persistence.mybatis.governance;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface AgentBudgetReservationMapper extends BaseMapper<AgentBudgetReservationEntity> {

    @Select("""
            select b.id,
                   b.tenant_id,
                   b.source_app_id,
                   b.run_id,
                   b.run_step_id,
                   b.tool_call_id,
                   b.reservation_scope,
                   b.budget_code,
                   b.budget_unit,
                   b.reserved_amount,
                   b.consumed_amount,
                   b.reservation_group_key,
                   b.idempotency_key,
                   b.status,
                   b.settled_at,
                   b.created_at,
                   b.updated_at,
                   b.version_no
            from agent_budget_reservation b
            where b.tenant_id = #{tenantId}
              and b.source_app_id = #{sourceAppId}
              and b.run_id = #{runId}
              and b.reservation_group_key = #{reservationGroupKey}
            order by b.id asc
            for update
            """)
    @Results(id = "agentBudgetReservationMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "run_id", property = "runId"),
            @Result(column = "run_step_id", property = "runStepId"),
            @Result(column = "tool_call_id", property = "toolCallId"),
            @Result(column = "reservation_scope", property = "reservationScope"),
            @Result(column = "budget_code", property = "budgetCode"),
            @Result(column = "budget_unit", property = "budgetUnit"),
            @Result(column = "reserved_amount", property = "reservedAmount"),
            @Result(column = "consumed_amount", property = "consumedAmount"),
            @Result(column = "reservation_group_key", property = "reservationGroupKey"),
            @Result(column = "idempotency_key", property = "idempotencyKey"),
            @Result(column = "status", property = "status"),
            @Result(column = "settled_at", property = "settledAt"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    List<AgentBudgetReservationEntity> selectGroupForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("reservationGroupKey") String reservationGroupKey
    );

    @Select("""
            select b.id,
                   b.tenant_id,
                   b.source_app_id,
                   b.run_id,
                   b.run_step_id,
                   b.tool_call_id,
                   b.reservation_scope,
                   b.budget_code,
                   b.budget_unit,
                   b.reserved_amount,
                   b.consumed_amount,
                   b.reservation_group_key,
                   b.idempotency_key,
                   b.status,
                   b.settled_at,
                   b.created_at,
                   b.updated_at,
                   b.version_no
            from agent_budget_reservation b
            where b.id = #{reservationId}
              and b.tenant_id = #{tenantId}
              and b.source_app_id = #{sourceAppId}
            for update
            """)
    @ResultMap("agentBudgetReservationMap")
    AgentBudgetReservationEntity selectByIdScopeForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("reservationId") Long reservationId
    );

    @Select("""
            select b.budget_unit,
                   sum(case when b.status in ('RESERVED', 'UNCERTAIN') then b.reserved_amount else b.consumed_amount end) as reserved_amount
            from agent_budget_reservation b
            where b.tenant_id = #{tenantId} and b.source_app_id = #{sourceAppId}
              and b.run_id = #{runId} and b.status <> 'RELEASED'
            group by b.budget_unit
            """)
    @ResultMap("agentBudgetReservationMap")
    List<AgentBudgetReservationEntity> selectCommittedByRun(
            @Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId);

    @Update("""
            update agent_budget_reservation
            set reserved_amount = #{entity.reservedAmount},
                consumed_amount = #{entity.consumedAmount},
                status = #{entity.status},
                settled_at = #{entity.settledAt,jdbcType=TIMESTAMP},
                updated_at = #{entity.updatedAt},
                version_no = #{entity.versionNo}
            where id = #{entity.id}
              and tenant_id = #{entity.tenantId}
              and source_app_id = #{entity.sourceAppId}
              and version_no = #{expectedVersionNo}
            """)
    int updateIfVersionMatches(
            @Param("entity") AgentBudgetReservationEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );

    @Update("""
            update agent_budget_reservation
            set status = 'RELEASED',
                settled_at = #{releasedAt},
                updated_at = #{releasedAt},
                version_no = version_no + 1
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and run_id = #{runId}
              and status = 'RESERVED'
            """)
    int releaseAllReservedForRun(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("releasedAt") Instant releasedAt
    );
}
