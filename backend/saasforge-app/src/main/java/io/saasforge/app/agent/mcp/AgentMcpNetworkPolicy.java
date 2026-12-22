package io.saasforge.app.agent.mcp;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Validated addresses are returned for transport pinning; no second DNS lookup is allowed. */
public final class AgentMcpNetworkPolicy {
    private final Set<String> privateNetworkOrigins;
    private final HostResolver resolver;

    public AgentMcpNetworkPolicy(Set<String> privateNetworkOrigins, HostResolver resolver) {
        this.privateNetworkOrigins = Set.copyOf(privateNetworkOrigins);
        this.resolver = resolver;
    }

    public List<InetAddress> approve(AgentMcpConnection connection) {
        URI uri = URI.create(connection.endpointUri());
        JsonNode policy = connection.egressPolicy();
        validateConfiguration(connection);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        JsonNode allowedHosts = policy.has("allowedHosts") ? policy.path("allowedHosts") : policy.path("allowHosts");
        if (allowedHosts.isTextual()) {
            allowedHosts = tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode().add(allowedHosts);
        }
        boolean explicitlyAllowed = allowedHosts.isArray()
                && java.util.stream.StreamSupport.stream(allowedHosts.spliterator(), false)
                .anyMatch(node -> node.isTextual() && host.equals(node.asText().toLowerCase(Locale.ROOT)));
        if ((policy.has("allowedHosts") || policy.has("allowHosts")) && !explicitlyAllowed) {
            throw new AgentMcpClientException("MCP_EGRESS_HOST_DENIED");
        }
        boolean privateAllowed = explicitlyAllowed && policy.path("allowPrivateNetwork").asBoolean(false)
                && privateNetworkOrigins.contains(origin(uri));
        try {
            InetAddress[] addresses = resolver.resolve(host);
            if (addresses == null || addresses.length == 0
                    || (!privateAllowed && Arrays.stream(addresses).anyMatch(address -> !io.saasforge.common.http.PublicNetworkAddress.isPublicAddress(address)))) {
                throw new AgentMcpClientException("MCP_EGRESS_ADDRESS_DENIED");
            }
            return List.copyOf(Arrays.asList(addresses));
        } catch (UnknownHostException exception) {
            throw new AgentMcpClientException("MCP_DNS_FAILED");
        }
    }

    public static void validateConfiguration(AgentMcpConnection connection) {
        JsonNode policy = connection.egressPolicy();
        policy.propertyNames().iterator().forEachRemaining(field -> {
            if (!Set.of("allowedHosts", "allowHosts", "allowPrivateNetwork").contains(field)) {
                throw new AgentMcpClientException("MCP_EGRESS_POLICY_INVALID");
            }
        });
        if (policy.has("allowedHosts") && policy.has("allowHosts")) {
            throw new AgentMcpClientException("MCP_EGRESS_POLICY_INVALID");
        }
        if (policy.has("allowPrivateNetwork") && !policy.get("allowPrivateNetwork").isBoolean()) {
            throw new AgentMcpClientException("MCP_EGRESS_POLICY_INVALID");
        }
        JsonNode hosts = policy.has("allowedHosts") ? policy.get("allowedHosts") : policy.get("allowHosts");
        if (hosts != null) {
            if (hosts.isTextual() && policy.has("allowHosts")) {
                hosts = tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode().add(hosts);
            }
            if (!hosts.isArray()) {
                throw new AgentMcpClientException("MCP_EGRESS_POLICY_INVALID");
            }
            for (JsonNode host : hosts) {
                if (!host.isTextual() || !host.asText().matches("[A-Za-z0-9.\\[\\]:-]+")) {
                    throw new AgentMcpClientException("MCP_EGRESS_POLICY_INVALID");
                }
            }
        }
    }

    public List<InetAddress> approve(AgentMcpConnection connection, java.time.Duration remaining) {
        var task = new java.util.concurrent.FutureTask<List<InetAddress>>(() -> approve(connection));
        Thread.startVirtualThread(task);
        try {
            return task.get(Math.max(1L, remaining.toNanos()), java.util.concurrent.TimeUnit.NANOSECONDS);
        } catch (java.util.concurrent.TimeoutException exception) {
            throw new AgentMcpClientException("MCP_DEADLINE_EXCEEDED");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AgentMcpClientException("MCP_REQUEST_INTERRUPTED");
        } catch (java.util.concurrent.ExecutionException exception) {
            if (exception.getCause() instanceof AgentMcpClientException safe) {
                throw safe;
            }
            throw new AgentMcpClientException("MCP_DNS_FAILED");
        } finally {
            task.cancel(true);
        }
    }

    public static String origin(URI uri) {
        return "https://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + (uri.getPort() < 0 ? 443 : uri.getPort());
    }

    @FunctionalInterface
    public interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }
}
