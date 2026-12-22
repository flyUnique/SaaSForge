package io.saasforge.app.credential.mcp;

import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

public final class AgentMcpCredentialSlots {
    public record Slot(String header, AgentMcpAuthentication.Scheme scheme, Long bindingId) {
        public Slot {
            header = AgentMcpAuthentication.canonicalHeader(header);
        }
    }

    private final JdbcTemplate jdbc;

    public AgentMcpCredentialSlots(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Slot> find(AgentMcpConnection connection) {
        return find(AgentMcpCredentialPolicy.scope(connection), connection.id());
    }

    public List<Slot> find(CredentialScope owner, Long connectionId) {
        return jdbc.query("""
                select header_name, scheme, binding_id from agent_mcp_auth_binding
                where app_id=? and tenant_id=? and connection_id=? order by header_name
                """, (rs, row) -> new Slot(rs.getString(1), AgentMcpAuthentication.Scheme.valueOf(rs.getString(2)),
                        rs.getObject(3, Long.class)), owner.appId(), owner.tenantId(), connectionId);
    }

    public void insert(AgentMcpConnection connection, Slot slot) {
        jdbc.update("""
                insert into agent_mcp_auth_binding(id, app_id, tenant_id, connection_id, header_name, scheme, binding_id)
                values (?, ?, ?, ?, ?, ?, ?)
                """, MybatisPlusIdGenerator.nextId(), connection.scope().appId(), connection.scope().tenantId(), connection.id(), slot.header(),
                slot.scheme().name(), slot.bindingId());
    }

    public void attach(AgentMcpConnection connection, Slot slot, Long bindingId) {
        if (jdbc.update("""
                update agent_mcp_auth_binding set binding_id=?
                where app_id=? and tenant_id=? and connection_id=? and header_name=? and scheme=? and binding_id is null
                """, bindingId, connection.scope().appId(), connection.scope().tenantId(), connection.id(), slot.header(),
                slot.scheme().name()) != 1) throw new IllegalStateException("MCP_CREDENTIAL_SLOT_CHANGED");
    }

    public void remove(AgentMcpConnection connection, Slot slot) {
        if (jdbc.update("""
                delete from agent_mcp_auth_binding
                where app_id=? and tenant_id=? and connection_id=? and header_name=? and scheme=? and binding_id=?
                """, connection.scope().appId(), connection.scope().tenantId(), connection.id(), slot.header(),
                slot.scheme().name(), slot.bindingId()) != 1) throw new IllegalStateException("MCP_CREDENTIAL_SLOT_CHANGED");
    }
}
