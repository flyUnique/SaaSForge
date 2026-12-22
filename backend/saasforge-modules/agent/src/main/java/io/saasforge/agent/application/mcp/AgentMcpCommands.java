package io.saasforge.agent.application.mcp;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import java.util.List;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public final class AgentMcpCommands {

    private AgentMcpCommands() {
    }

    public record CreateConnection(
            String code,
            String name,
            String description,
            AgentMcpTransport transport,
            String endpointUri,
            List<AgentMcpAuthentication.Selection> credentialBindings,
            JsonNode egressPolicy
    ) {

        public CreateConnection {
            code = AgentContracts.requireNonBlank(code, "code");
            name = AgentContracts.requireNonBlank(name, "name");
            if (description != null) {
                description = description.trim();
            }
            Objects.requireNonNull(transport, "transport must not be null");
            endpointUri = AgentContracts.requireNonBlank(endpointUri, "endpointUri");
            credentialBindings = AgentMcpAuthentication.selections(credentialBindings);
            Objects.requireNonNull(egressPolicy, "egressPolicy must not be null");
            egressPolicy = egressPolicy.deepCopy();
        }
    }

    public record UpdateConnection(
            Long connectionId,
            String name,
            String description,
            AgentMcpTransport transport,
            String endpointUri,
            List<AgentMcpAuthentication.Selection> credentialBindings,
            JsonNode egressPolicy,
            long expectedVersionNo
    ) {

        public UpdateConnection {
            connectionId = AgentContracts.requirePositiveId(connectionId, "connectionId");
            name = AgentContracts.requireNonBlank(name, "name");
            if (description != null) {
                description = description.trim();
            }
            Objects.requireNonNull(transport, "transport must not be null");
            endpointUri = AgentContracts.requireNonBlank(endpointUri, "endpointUri");
            credentialBindings = credentialBindings == null ? null : AgentMcpAuthentication.selections(credentialBindings);
            egressPolicy = egressPolicy == null ? null : egressPolicy.deepCopy();
            expectedVersionNo = AgentContracts.requireNonNegative(expectedVersionNo, "expectedVersionNo");
        }
    }




}
