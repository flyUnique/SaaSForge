package io.saasforge.credential.core.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.HttpsOrigins;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/** Safe identity of a verified destination. The owning adapter derives it from live configuration. */
public record CredentialTarget(Kind kind, String identity,
        @JsonInclude(JsonInclude.Include.NON_NULL) CredentialAuthenticationScheme nativeScheme) {
    public enum Kind { HTTPS, LOOPBACK_HTTP, JDBC, BROKER, NATIVE_PROVIDER }

    public CredentialTarget(Kind kind, String identity) {
        this(kind, identity, null);
    }

    public CredentialTarget {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(identity);
        if (nativeScheme != null && nativeScheme.nativeTargetKind() != kind) throw nativeTargetInvalid();
        if (kind == Kind.HTTPS) {
            if (identity.length() > 512 || !identity.equals(HttpsOrigins.canonical(URI.create(identity)))) {
                throw new IllegalArgumentException("CREDENTIAL_ORIGIN_INVALID");
            }
        } else {
            requireDigest(identity);
        }
    }

    public static CredentialTarget https(URI target) {
        return new CredentialTarget(Kind.HTTPS, HttpsOrigins.canonical(target));
    }

    /** The registered owning adapter supplies the protocol and its non-secret HTTPS endpoint configuration. */
    public static CredentialTarget nativeProvider(CredentialAuthenticationScheme scheme, String protocol,
            String protocolVersion, Collection<URI> endpoints) {
        if (scheme == null || scheme.nativeTargetKind() != Kind.NATIVE_PROVIDER) throw nativeTargetInvalid();
        return nativeTarget(scheme, protocol, protocolVersion, endpoints, CredentialTarget::providerEndpoint);
    }

    /** Broker endpoint identities are explicit TCP or TLS socket addresses. */
    public static CredentialTarget rocketMq(String protocolVersion, Collection<URI> endpoints) {
        return nativeTarget(CredentialAuthenticationScheme.ROCKETMQ_ACL, "ROCKETMQ", protocolVersion, endpoints,
                CredentialTarget::rocketMqEndpoint);
    }

    /** Rehydrates the already verified digest using the binding's persisted authentication scheme. */
    public static CredentialTarget fromBinding(Kind kind, String identity, CredentialAuthenticationScheme scheme) {
        return new CredentialTarget(kind, identity, scheme.nativeTargetKind() == null ? null : scheme);
    }

    public boolean accepts(CredentialAuthenticationScheme scheme) {
        return scheme.nativeTargetKind() == null ? nativeScheme == null : nativeScheme == scheme;
    }

    private static CredentialTarget nativeTarget(CredentialAuthenticationScheme scheme, String protocol,
            String protocolVersion, Collection<URI> endpoints, Function<URI, String> canonicalize) {
        if (protocol == null || !protocol.matches("[A-Z][A-Z0-9_]{0,63}")
                || protocolVersion == null || !protocolVersion.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,31}")
                || endpoints == null || endpoints.isEmpty()) {
            throw nativeTargetInvalid();
        }
        var parts = new ArrayList<String>();
        parts.add("credential-native-target-v1");
        parts.add(scheme.name());
        parts.add(protocol);
        parts.add(protocolVersion);
        endpoints.stream().map(canonicalize).distinct().sorted().forEach(parts::add);
        return new CredentialTarget(scheme.nativeTargetKind(), Sha256Digests.framed(parts.toArray(String[]::new)), scheme);
    }

    private static String providerEndpoint(URI endpoint) {
        if (endpoint == null || endpoint.getRawQuery() != null) throw nativeTargetInvalid();
        String origin = HttpsOrigins.canonical(endpoint);
        String path = endpoint.getRawPath();
        // The empty path and "/" both use the HTTP root. Other paths keep their exact spelling on the wire.
        return path.isEmpty() || "/".equals(path) ? origin : origin + path;
    }

    private static String rocketMqEndpoint(URI endpoint) {
        if (endpoint == null || endpoint.getScheme() == null || endpoint.getHost() == null
                || endpoint.getHost().endsWith(".") || endpoint.getPort() < 1 || endpoint.getPort() > 65535
                || endpoint.getRawUserInfo() != null || endpoint.getRawQuery() != null || endpoint.getRawFragment() != null
                || !endpoint.getRawPath().isEmpty()) {
            throw nativeTargetInvalid();
        }
        String transport = endpoint.getScheme().toLowerCase(Locale.ROOT);
        if (!"tcp".equals(transport) && !"tls".equals(transport)) throw nativeTargetInvalid();
        return transport + "://" + endpoint.getHost().toLowerCase(Locale.ROOT) + ":" + endpoint.getPort();
    }

    static void requireDigest(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("CREDENTIAL_CONFIGURATION_DIGEST_INVALID");
        }
    }

    private static IllegalArgumentException nativeTargetInvalid() {
        return new IllegalArgumentException("CREDENTIAL_NATIVE_TARGET_INVALID");
    }
}
