package io.saasforge.agent.port.mcp;

import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.security.SecurityContext;

import java.util.List;

/** Joins the owning connection's transaction. A null selection retains its existing credentials. */
public interface AgentMcpCredentialManager {
    AgentMcpCredentialManager UNCONFIGURED = new AgentMcpCredentialManager() {
        @Override
        public void replace(SecurityContext context, AgentMcpConnection previous, AgentMcpConnection current,
                List<AgentMcpAuthentication.Selection> selections) {
            if (selections != null && !selections.isEmpty()) {
                throw new IllegalStateException("MCP_CREDENTIAL_MANAGER_UNAVAILABLE");
            }
        }

        @Override
        public List<AgentMcpAuthentication.View> view(SecurityContext context, AgentMcpConnection connection) {
            return List.of();
        }
    };

    void replace(SecurityContext context, AgentMcpConnection previous, AgentMcpConnection current,
            List<AgentMcpAuthentication.Selection> selections);

    List<AgentMcpAuthentication.View> view(SecurityContext context, AgentMcpConnection connection);
}
