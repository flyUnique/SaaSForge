package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;

import java.util.Locale;
import java.util.Set;

public record ManagedFunctionSessionRouting(
        ManagedFunctionSessionRoutingType type,
        String keyName
) {

    private static final String HTTP_TOKEN = "[!#$%&'*+.^_`|~0-9A-Za-z-]+";
    private static final Set<String> FORBIDDEN = Set.of(
            "authorization", "cookie", "host", "content-length", "connection", "transfer-encoding", "forwarded");

    public ManagedFunctionSessionRouting {
        if (type == null) {
            throw new IllegalArgumentException("managed function session routing type is required");
        }
        if (type == ManagedFunctionSessionRoutingType.NONE) {
            if (keyName != null) {
                throw new IllegalArgumentException("NONE session routing must not declare a key name");
            }
        } else if (type == ManagedFunctionSessionRoutingType.HEADER) {
            if (keyName == null || !keyName.matches(HTTP_TOKEN)) {
                throw new IllegalArgumentException("session routing header name must be an RFC 9110 token");
            }
            String normalized = keyName.toLowerCase(Locale.ROOT);
            if (FORBIDDEN.contains(normalized) || normalized.startsWith("x-forwarded-")) {
                throw new IllegalArgumentException("session routing header name is reserved");
            }
        } else if (keyName == null || !keyName.matches(HTTP_TOKEN)) {
            throw new IllegalArgumentException("session routing cookie name must be an RFC 6265 token");
        }
    }

    public static ManagedFunctionSessionRouting none() {
        return new ManagedFunctionSessionRouting(ManagedFunctionSessionRoutingType.NONE, null);
    }

    public static ManagedFunctionSessionRouting header(String headerName) {
        return new ManagedFunctionSessionRouting(ManagedFunctionSessionRoutingType.HEADER, headerName);
    }

    public static ManagedFunctionSessionRouting cookie(String cookieName) {
        return new ManagedFunctionSessionRouting(ManagedFunctionSessionRoutingType.COOKIE, cookieName);
    }
}
