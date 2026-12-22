package io.saasforge.app.agent.lifecycle;

import io.saasforge.agent.port.metadata.AgentMcpBindingHistory;
import io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy;
import io.saasforge.metadata.MetadataOwner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public final class JdbcAgentMcpBindingHistory implements AgentMcpBindingHistory {
    private final JdbcTemplate jdbc;

    public JdbcAgentMcpBindingHistory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean hasHistory(MetadataOwner owner, Long connectionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from credential_binding
                  where consumer_owner_scope='TENANT' and consumer_app_id=? and consumer_tenant_id=?
                    and consumer_type=? and consumer_id=?)
                """, Boolean.class, owner.appId(), owner.tenantId(), AgentMcpCredentialPolicy.TYPE, connectionId));
    }
}
