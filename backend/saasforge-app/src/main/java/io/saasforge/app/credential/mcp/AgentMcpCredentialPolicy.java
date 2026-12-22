package io.saasforge.app.credential.mcp;

import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;

import java.net.URI;
import java.util.List;

public final class AgentMcpCredentialPolicy {
    public static final String TYPE = "AGENT_MCP_CONNECTION";

    private AgentMcpCredentialPolicy() { }

    public static CredentialScope scope(AgentMcpConnection connection) {
        return new CredentialScope(connection.scope().appId(), connection.scope().tenantId());
    }

    public static CredentialConsumerRef consumer(AgentMcpConnection connection) {
        return new CredentialConsumerRef(TYPE, connection.id());
    }

    public static String purpose(String header) {
        return "MCP_" + AgentCanonicalJson.sha256Value(header).substring(0, 28).toUpperCase(java.util.Locale.ROOT);
    }

    public static CredentialAuthenticationScheme scheme(AgentMcpAuthentication.Scheme scheme) {
        return CredentialAuthenticationScheme.valueOf(scheme.name());
    }

    public static CredentialConsumerPolicy policy(AgentMcpConnection connection, String header, AgentMcpAuthentication.Scheme scheme) {
        var target = URI.create(connection.endpointUri());
        var digest = AgentCanonicalJson.sha256Value(List.of(target.toASCIIString(), connection.transport().name(),
                connection.egressPolicy(), header, scheme.name()));
        return new CredentialConsumerPolicy(CredentialTarget.https(target), connection.securityRevision(), digest);
    }

    public static boolean owns(AgentMcpConnection connection, AgentMcpCredentialSlots.Slot slot, CredentialBinding binding) {
        return binding.id().equals(slot.bindingId()) && sameOwner(connection, binding)
                && purpose(slot.header()).equals(binding.purpose()) && scheme(slot.scheme()) == binding.scheme()
                && binding.fixedMaterialVersion() == null
                && policy(connection, slot.header(), slot.scheme()).equals(binding.consumerPolicy());
    }

    static boolean sameOwner(AgentMcpConnection connection, CredentialBinding binding) {
        var owner = scope(connection);
        return owner.equals(binding.scope()) && owner.equals(binding.consumerScope())
                && consumer(connection).equals(binding.consumer());
    }
}
