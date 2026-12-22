package io.saasforge.fileparsing.core.delivery;

import io.saasforge.common.http.HttpsOrigins;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** The immutable coordinate and current CAS of a tenant-owned completion subscription. */
public record FileParseDeliverySubscription(Long id, Long appId, Long tenantId, String code,
        Definition definition, long versionNo, Long bindingId, String importedLoopbackEndpointDigest) {

    public FileParseDeliverySubscription(Long id, Long appId, Long tenantId, String code,
            Definition definition, long versionNo, Long bindingId) {
        this(id, appId, tenantId, code, definition, versionNo, bindingId, null);
    }

    public FileParseDeliverySubscription {
        requireId(id);
        requireId(appId);
        requireId(tenantId);
        requireCode(code);
        Objects.requireNonNull(definition);
        if (versionNo < 0) throw new IllegalArgumentException("FILE_PARSE_DELIVERY_VERSION_INVALID");
        if (bindingId != null) requireId(bindingId);
        if (importedLoopbackEndpointDigest != null && !importedLoopbackEndpointDigest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("FILE_PARSE_DELIVERY_LOOPBACK_PROOF_INVALID");
        }
    }

    public static void requireCode(String code) {
        if (code == null || !code.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}")) {
            throw new IllegalArgumentException("FILE_PARSE_DELIVERY_CODE_INVALID");
        }
    }

    private static void requireId(Long id) {
        if (id == null || id <= 0) throw new IllegalArgumentException("FILE_PARSE_DELIVERY_ID_INVALID");
    }

    public record Definition(URI endpoint, Set<FileParseCompletionFact.Kind> kinds, boolean active,
            boolean allowLoopbackHttp) {
        private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");

        public Definition {
            endpoint = canonicalEndpoint(endpoint, allowLoopbackHttp);
            kinds = Set.copyOf(Objects.requireNonNull(kinds));
            if (kinds.isEmpty()) throw new IllegalArgumentException("FILE_PARSE_DELIVERY_KINDS_REQUIRED");
        }

        public static URI canonicalEndpoint(URI endpoint, boolean allowLoopbackHttp) {
            if (endpoint == null || endpoint.getScheme() == null || endpoint.getHost() == null || endpoint.getRawUserInfo() != null
                    || endpoint.getRawFragment() != null || endpoint.getPort() == 0 || endpoint.getPort() > 65535
                    || endpoint.toASCIIString().length() > 2048) {
                throw new IllegalArgumentException("FILE_PARSE_DELIVERY_ENDPOINT_INVALID");
            }
            String scheme = endpoint.getScheme().toLowerCase(Locale.ROOT);
            String host = endpoint.getHost().toLowerCase(Locale.ROOT);
            boolean http = "http".equals(scheme);
            if (http) {
                if (!allowLoopbackHttp || !LOOPBACK_HOSTS.contains(host)) {
                    throw new IllegalArgumentException("FILE_PARSE_DELIVERY_LOOPBACK_DENIED");
                }
            } else {
                HttpsOrigins.canonical(endpoint);
                if (allowLoopbackHttp) throw new IllegalArgumentException("FILE_PARSE_DELIVERY_ENDPOINT_INVALID");
            }
            rejectSecretQuery(endpoint.getRawQuery());
            String path = endpoint.getRawPath();
            String port = endpoint.getPort() == -1 || endpoint.getPort() == (http ? 80 : 443)
                    ? "" : ":" + endpoint.getPort();
            String query = endpoint.getRawQuery() == null ? "" : "?" + endpoint.getRawQuery();
            URI normalized = URI.create(scheme + "://" + host + port + (path.isEmpty() ? "/" : path) + query).normalize();
            return URI.create(normalized.toASCIIString());
        }

        public String digest() {
            return sha256(endpoint.toASCIIString() + "\n" + kinds.stream().sorted().toList() + "\n"
                    + active + "\n" + allowLoopbackHttp);
        }

        public String endpointDigest() {
            return sha256(endpoint.toASCIIString());
        }

        @Override public String toString() { return "FileParseDeliveryDefinition[redacted]"; }

        private static void rejectSecretQuery(String query) {
            if (query == null) return;
            for (String part : query.split("[&;]")) {
                String name = URLDecoder.decode(part.split("=", 2)[0], StandardCharsets.UTF_8)
                        .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
                if (name.matches(".*(token|secret|signature|password|credential|authorization|apikey).*")
                        || Set.of("sig", "key", "auth", "code", "xamzsecuritytoken", "xamzsignature").contains(name)) {
                    throw new IllegalArgumentException("FILE_PARSE_DELIVERY_SECRET_QUERY_FORBIDDEN");
                }
            }
        }

        private static String sha256(String value) {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(value.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException unavailable) {
                throw new IllegalStateException("FILE_PARSE_DELIVERY_DIGEST_UNAVAILABLE");
            }
        }
    }
}
