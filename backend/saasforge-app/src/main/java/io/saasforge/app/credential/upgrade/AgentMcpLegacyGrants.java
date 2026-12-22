package io.saasforge.app.credential.upgrade;

import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Offline reader for the deployed tuples the old MCP connector could resolve. */
public final class AgentMcpLegacyGrants {
    public record Coordinate(String reference, Long appId, Long tenantId, String endpointUri, String headerName) {
        public Coordinate {
            if (reference == null || !(reference.startsWith("secret://") || reference.startsWith("vault://"))
                    || reference.length() > 1024 || reference.chars().anyMatch(Character::isISOControl)) {
                throw failure("MCP_LEGACY_GRANT_INVALID");
            }
            new CredentialScope(appId, tenantId);
            var endpoint = URI.create(endpointUri);
            if (!"https".equalsIgnoreCase(endpoint.getScheme()) || endpoint.getHost() == null
                    || endpoint.getUserInfo() != null || endpoint.getFragment() != null
                    || !endpoint.normalize().toString().equals(endpointUri)) throw failure("MCP_LEGACY_GRANT_INVALID");
            headerName = AgentMcpAuthentication.canonicalHeader(headerName);
        }

        @Override public String toString() { return "McpLegacyCoordinate[redacted]"; }
    }

    public record Grant(String reference, Long appId, Long tenantId, String endpointUri,
            String headerName, String envVariableName) {
        public Grant {
            new Coordinate(reference, appId, tenantId, endpointUri, headerName);
            if (envVariableName == null || !envVariableName.matches("[A-Za-z_][A-Za-z0-9_]{0,127}")) {
                throw failure("MCP_LEGACY_GRANT_INVALID");
            }
        }

        Coordinate coordinate() { return new Coordinate(reference, appId, tenantId, endpointUri, headerName); }

        @Override public String toString() { return "McpLegacyGrant[redacted]"; }
    }

    public record Mapping(Grant grant, AgentMcpAuthentication.Scheme scheme) {
        public Mapping {
            Objects.requireNonNull(grant);
            Objects.requireNonNull(scheme);
        }

        @Override public String toString() { return "McpLegacyMapping[redacted]"; }
    }

    private final Map<Coordinate, Grant> grants;

    public AgentMcpLegacyGrants(List<Grant> supplied) {
        var indexed = new HashMap<Coordinate, Grant>();
        for (var grant : supplied) {
            if (indexed.putIfAbsent(grant.coordinate(), grant) != null) throw failure("MCP_LEGACY_GRANT_AMBIGUOUS");
        }
        grants = Map.copyOf(indexed);
    }

    public Grant find(Coordinate coordinate) {
        return grants.get(coordinate);
    }

    static boolean sameGrant(Grant first, Grant second) {
        return first != null && first.coordinate().equals(second.coordinate())
                && first.envVariableName().equals(second.envVariableName());
    }

    public CredentialMaterial read(Mapping mapping, Function<String, String> environment) {
        if (!sameGrant(find(mapping.grant().coordinate()), mapping.grant())) throw failure("MCP_LEGACY_GRANT_DENIED");
        String value = environment.apply(mapping.grant().envVariableName());
        if (value == null || value.isBlank()) throw failure("MATERIAL_MISSING");
        if (value.chars().anyMatch(Character::isISOControl) || value.length() > 8192) {
            throw failure("MCP_LEGACY_MATERIAL_INVALID");
        }
        try {
            return switch (mapping.scheme()) {
                case API_KEY -> new CredentialMaterial.ApiKey(value);
                case BEARER -> {
                    if (!value.regionMatches(true, 0, "Bearer ", 0, 7)
                            || !value.substring(7).matches("[A-Za-z0-9._~+/-]+=*")) {
                        throw failure("MCP_LEGACY_MATERIAL_INVALID");
                    }
                    yield new CredentialMaterial.BearerToken(value.substring(7), null);
                }
            };
        } catch (IllegalArgumentException invalid) {
            throw failure("MCP_LEGACY_MATERIAL_INVALID");
        }
    }
}
