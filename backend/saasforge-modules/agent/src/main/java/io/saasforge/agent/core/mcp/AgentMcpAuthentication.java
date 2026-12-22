package io.saasforge.agent.core.mcp;

import io.saasforge.agent.core.support.AgentContracts;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class AgentMcpAuthentication {
    public static final int MAX_HEADERS = 8;
    private static final Set<String> RESERVED = Set.of("host", "content-type", "content-length", "accept",
            "connection", "transfer-encoding", "cookie", "mcp-session-id", "mcp-protocol-version",
            "proxy-authorization", "expect", "upgrade", "te", "trailer", "keep-alive");

    private AgentMcpAuthentication() { }

    public enum Scheme { API_KEY, BEARER }

    public record Selection(String header, Scheme scheme, Long credentialId) {
        public Selection {
            header = canonicalHeader(header);
            Objects.requireNonNull(scheme, "credential scheme is required");
            credentialId = AgentContracts.requirePositiveId(credentialId, "credentialId");
        }
    }

    public record View(String header, Scheme scheme, Long credentialId) { }

    public static String canonicalHeader(String supplied) {
        if (supplied == null || !supplied.matches("[A-Za-z0-9-]{1,64}")) {
            throw new IllegalArgumentException("MCP_CREDENTIAL_HEADER_DENIED");
        }
        String header = supplied.toLowerCase(Locale.ROOT);
        if (RESERVED.contains(header)) throw new IllegalArgumentException("MCP_CREDENTIAL_HEADER_DENIED");
        return header;
    }

    public static List<Selection> selections(List<Selection> supplied) {
        var selections = supplied == null ? List.<Selection>of() : List.copyOf(supplied);
        var headers = new HashSet<String>();
        if (selections.size() > MAX_HEADERS || selections.stream().anyMatch(selection -> !headers.add(selection.header()))) {
            throw new IllegalArgumentException("MCP_CREDENTIAL_HEADERS_INVALID");
        }
        return selections;
    }
}
