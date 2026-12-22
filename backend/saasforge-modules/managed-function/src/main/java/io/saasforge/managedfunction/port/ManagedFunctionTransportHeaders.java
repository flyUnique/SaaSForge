package io.saasforge.managedfunction.port;

import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;

import java.net.URI;
import java.util.Optional;
import java.util.Objects;
import java.util.regex.Pattern;

public final class ManagedFunctionTransportHeaders {

    private static final Pattern TRACEPARENT_PATTERN = Pattern.compile(
            "00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}"
    );
    private static final ManagedFunctionTransportHeaders EMPTY = new ManagedFunctionTransportHeaders(null);

    private final String traceparent;
    private final URI bearerEndpoint;
    private final String bearerToken;
    private final AffinityBinding affinity;
    private final BearerGrant bearerGrant;

    public interface BearerGrant {
        String token();
        java.time.Duration remaining();
        void dispatch();
        void requireNoEcho(String value);
    }

    private ManagedFunctionTransportHeaders(String traceparent) {
        this(traceparent, null, null, null, null);
    }

    private ManagedFunctionTransportHeaders(
            String traceparent,
            URI bearerEndpoint,
            String bearerToken,
            AffinityBinding affinity, BearerGrant bearerGrant
    ) {
        if (traceparent != null && !TRACEPARENT_PATTERN.matcher(traceparent).matches()) {
            throw new IllegalArgumentException("traceparent must be a canonical W3C traceparent header");
        }
        this.traceparent = traceparent;
        this.bearerEndpoint = bearerEndpoint;
        this.bearerToken = bearerToken;
        this.affinity = affinity;
        this.bearerGrant = bearerGrant;
    }

    /** Credentials are supplied only by trusted infrastructure and bound to one exact target URI. */
    public ManagedFunctionTransportHeaders withBearerToken(URI endpoint, String token) {
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        if (token == null || token.isBlank() || token.contains("\r") || token.contains("\n")) {
            throw new IllegalArgumentException("invalid managed function transport credential");
        }
        return new ManagedFunctionTransportHeaders(traceparent, endpoint, token, affinity, null);
    }

    public ManagedFunctionTransportHeaders withBearerGrant(URI endpoint, BearerGrant grant) {
        Objects.requireNonNull(grant);
        var validated = withBearerToken(endpoint, grant.token());
        return new ManagedFunctionTransportHeaders(traceparent, endpoint, validated.bearerToken, affinity, grant);
    }

    public Optional<BearerGrant> bearerGrant() {
        return Optional.ofNullable(bearerGrant);
    }

    public ManagedFunctionTransportHeaders withSessionAffinity(
            ManagedFunctionTargetSnapshot target,
            String value
    ) {
        Objects.requireNonNull(target, "target must not be null");
        ManagedFunctionSessionRouting routing = target.sessionRouting();
        if (target.transport() != ManagedFunctionTransport.DIRECT_HTTP
                || routing.type() == ManagedFunctionSessionRoutingType.NONE) {
            throw new IllegalArgumentException("session affinity requires a Direct HTTP HEADER or COOKIE target");
        }
        if (value == null || value.isBlank() || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("invalid managed function session affinity value");
        }
        if (routing.type() == ManagedFunctionSessionRoutingType.COOKIE && !isCookieOctetValue(value)) {
            throw new IllegalArgumentException("managed function cookie affinity value must use RFC 6265 cookie octets");
        }
        return new ManagedFunctionTransportHeaders(traceparent, bearerEndpoint, bearerToken,
                new AffinityBinding(target.code(), target.routeConfigVersion(), target.endpoint(),
                        routing.type(), routing.keyName(), value), bearerGrant);
    }

    public Optional<SessionAffinityHeader> sessionAffinityFor(ManagedFunctionTargetSnapshot target) {
        Objects.requireNonNull(target, "target must not be null");
        if (affinity == null) {
            return Optional.empty();
        }
        if (!affinity.matches(target)) {
            throw new IllegalArgumentException("session affinity target mismatch");
        }
        if (affinity.routingType() == ManagedFunctionSessionRoutingType.COOKIE) {
            return Optional.of(new SessionAffinityHeader("Cookie", affinity.keyName() + '=' + affinity.value()));
        }
        return Optional.of(new SessionAffinityHeader(affinity.keyName(), affinity.value()));
    }

    public Optional<String> authorizationFor(URI endpoint) {
        if (bearerToken == null) {
            return Optional.empty();
        }
        if (!bearerEndpoint.equals(endpoint)) {
            throw new IllegalArgumentException("transport credential target mismatch");
        }
        return Optional.of("Bearer " + bearerToken);
    }

    public static ManagedFunctionTransportHeaders empty() {
        return EMPTY;
    }

    public static ManagedFunctionTransportHeaders ofTraceparent(String traceparent) {
        Objects.requireNonNull(traceparent, "traceparent must not be null");
        return new ManagedFunctionTransportHeaders(traceparent);
    }

    public Optional<String> traceparent() {
        return Optional.ofNullable(traceparent);
    }

    public boolean isEmpty() {
        return traceparent == null && bearerToken == null && affinity == null;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ManagedFunctionTransportHeaders that)) {
            return false;
        }
        return Objects.equals(traceparent, that.traceparent)
                && Objects.equals(bearerEndpoint, that.bearerEndpoint)
                && Objects.equals(bearerToken, that.bearerToken)
                && Objects.equals(affinity, that.affinity)
                && Objects.equals(bearerGrant, that.bearerGrant);
    }

    @Override
    public int hashCode() {
        return Objects.hash(traceparent, bearerEndpoint, bearerToken, affinity, bearerGrant);
    }

    @Override
    public String toString() {
        return isEmpty()
                ? "ManagedFunctionTransportHeaders[]"
                : "ManagedFunctionTransportHeaders[traceparent=" + (traceparent != null)
                        + ", authorization=" + (bearerToken != null ? "[REDACTED]" : "absent")
                        + ", sessionAffinity=" + (affinity != null ? "[REDACTED]" : "absent") + "]";
    }

    public record SessionAffinityHeader(String name, String value) {
        @Override
        public String toString() {
            return "SessionAffinityHeader[name=" + name + ", value=[REDACTED]]";
        }
    }

    private record AffinityBinding(
            String targetCode,
            String routeConfigVersion,
            URI endpoint,
            ManagedFunctionSessionRoutingType routingType,
            String keyName,
            String value
    ) {
        private boolean matches(ManagedFunctionTargetSnapshot target) {
            return targetCode.equals(target.code())
                    && routeConfigVersion.equals(target.routeConfigVersion())
                    && endpoint.equals(target.endpoint())
                    && routingType == target.sessionRouting().type()
                    && keyName.equals(target.sessionRouting().keyName());
        }

        @Override
        public String toString() {
            return "AffinityBinding[targetCode=" + targetCode + ", routeConfigVersion=" + routeConfigVersion
                    + ", endpoint=" + endpoint + ", routingType=" + routingType + ", keyName=" + keyName
                    + ", value=[REDACTED]]";
        }
    }

    private static boolean isCookieOctetValue(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character != 0x21
                    && !(character >= 0x23 && character <= 0x2B)
                    && !(character >= 0x2D && character <= 0x3A)
                    && !(character >= 0x3C && character <= 0x5B)
                    && !(character >= 0x5D && character <= 0x7E)) {
                return false;
            }
        }
        return true;
    }
}
