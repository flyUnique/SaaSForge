package io.saasforge.app.credential.mcp;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;

public final class AgentMcpCredentialCutover {
    public static final String BATCH = "AGENT_MCP";
    public static final String STAGE = "20261109155000";
    private static final String LEGACY_PROPERTY = "saasforge.agent.mcp-client.credential-grants";

    private AgentMcpCredentialCutover() { }

    public static void requireReady(CredentialAdoptionReadiness readiness, JdbcTemplate jdbc, Environment environment) {
        boolean configured;
        try {
            var grants = Binder.get(environment).bind(LEGACY_PROPERTY, Bindable.listOf(Map.class));
            configured = grants.isBound() && !grants.get().isEmpty();
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("CREDENTIAL_ADOPTION_LEGACY_CONFIGURED");
        }
        readiness.requireReady(BATCH, STAGE, configured);
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from agent_mcp_connection where secret_refs<>'{}'::jsonb)
                    or exists (select 1 from agent_mcp_auth_binding where binding_id is null)
                """, Boolean.class))) {
            throw new IllegalStateException("MCP_CREDENTIAL_CUTOVER_INCOMPLETE");
        }
    }

    public static boolean quiescent(JdbcTemplate jdbc) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select not exists (select 1 from agent_run
                    where status in ('QUEUED','RUNNING','WAITING_APPROVAL','CANCEL_REQUESTED'))
                and not exists (select 1 from agent_tool_call where status in ('EXECUTING','WAITING_APPROVAL','APPROVED'))
                and not exists (select 1 from agent_scope_session where lease_until>clock_timestamp())
                and not exists (select 1 from async_job where job_type='agent_run'
                    and status in ('PENDING','RUNNING','WAITING_RETRY','WAITING_INPUT','WAITING_CALLBACK'))
                and not exists (select 1 from workflow_node_attempt a join workflow_node_run n
                    on n.id=a.node_run_id and n.tenant_id=a.tenant_id and n.workflow_instance_id=a.workflow_instance_id
                    where n.node_type='TOOL' and a.status in ('QUEUED','CLAIMED','RUNNING','WAITING_SIGNAL','WAITING_TIMER','WAITING_APPROVAL'))
                """, Boolean.class));
    }
}
