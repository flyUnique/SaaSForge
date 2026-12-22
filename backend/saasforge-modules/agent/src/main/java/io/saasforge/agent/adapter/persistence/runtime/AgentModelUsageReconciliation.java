package io.saasforge.agent.adapter.persistence.runtime;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentMeasuredModelUsage;
import io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort;
import io.saasforge.ai.port.AiStreamAccounting;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.EnumMap;

/** Repairs accounting from native attempt evidence, independent of any output consumer. */
public final class AgentModelUsageReconciliation implements AsyncJobReconciliationContributor {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AgentRuntimeGovernancePort governance;

    public AgentModelUsageReconciliation(
            JdbcTemplate jdbc, ObjectMapper json, AgentRuntimeGovernancePort governance) {
        this.jdbc = jdbc;
        this.json = json;
        this.governance = governance;
    }

    private record Pending(
            AgentRuntimeScope scope,
            Long run,
            Long step,
            Long invocation,
            int attempt,
            String reservation,
            String summary) {}

    @Override
    public void reconcile(int limit) {
        if (limit < 0 || limit > 1000) throw new IllegalArgumentException("AGENT_INVALID_LIMIT");
        if (limit == 0) return;
        var pending =
                jdbc.query(
                        """
select distinct s.tenant_id,s.source_app_id,s.run_id,s.id,i.id,i.attempt_count,
       b.reservation_group_key,i.result_summary_payload::text
from agent_run_step s
join agent_budget_reservation b on b.tenant_id=s.tenant_id and b.source_app_id=s.source_app_id
    and b.run_id=s.run_id and b.run_step_id=s.id
join ai_invocation i on i.tenant_id=s.tenant_id and i.source_app_id=s.source_app_id
    and i.biz_type='AGENT_RUN' and i.biz_id=cast(s.run_id as text)
    and i.idempotency_key=b.reservation_group_key and i.idempotency_key=s.idempotency_key
where s.step_type='MODEL' and i.invocation_type='AGENT_MODEL_TURN'
    and i.status in ('RUNNING','SUCCEEDED','FAILED')
    and i.result_summary_payload->>'usageAttemptNo'=cast(i.attempt_count as text)
    and b.status='UNCERTAIN' and b.budget_unit in ('MODEL_TURN','INPUT_TOKEN','OUTPUT_TOKEN')
    and (i.result_summary_payload #>> '{streamAccounting,usage,promptTokens}' is not null
         or (b.budget_unit='MODEL_TURN' and i.result_summary_payload #>> '{streamAccounting,dispatched}'='true'))
order by s.tenant_id,s.source_app_id,s.run_id,s.id,i.id limit ?
""",
                        (r, n) ->
                                new Pending(
                                        new AgentRuntimeScope(r.getLong(1), r.getLong(2)),
                                        r.getLong(3),
                                        r.getLong(4),
                                        r.getLong(5),
                                        r.getInt(6),
                                        r.getString(7),
                                        r.getString(8)),
                        limit);
        for (var p : pending) {
            try {
                var accounting =
                        json.treeToValue(
                                json.readTree(p.summary()).get("streamAccounting"),
                                AiStreamAccounting.class);
                var amounts = new EnumMap<AgentBudgetUnit, BigDecimal>(AgentBudgetUnit.class);
                if (accounting.dispatched())
                    amounts.put(AgentBudgetUnit.MODEL_TURN, BigDecimal.ONE);
                if (accounting.usage().known()) {
                    amounts.put(
                            AgentBudgetUnit.INPUT_TOKEN,
                            BigDecimal.valueOf(accounting.usage().promptTokens()));
                    amounts.put(
                            AgentBudgetUnit.OUTPUT_TOKEN,
                            BigDecimal.valueOf(accounting.usage().completionTokens()));
                }
                governance.reconcileModelTurn(
                        new AgentMeasuredModelUsage(
                                p.scope(),
                                p.run(),
                                p.step(),
                                p.reservation(),
                                p.invocation(),
                                new AgentUsageDelta(amounts),
                                "native:" + p.invocation() + ":" + p.attempt(),
                                amounts.keySet()));
            } catch (tools.jackson.core.JacksonException invalid) {
                throw new IllegalStateException("AGENT_USAGE_EVIDENCE_INVALID");
            }
        }
    }
}
