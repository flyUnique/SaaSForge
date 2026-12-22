package io.saasforge.common.http;

import io.saasforge.metadata.MetadataOwner;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** Managed authorization at the outbound adapter, scoped to one physical provider effect. */
public interface ProviderHttpCredentials {
    enum Protocol { OPENAI_COMPATIBLE, CUSTOM_OCR, MANAGED_FUNCTION_OPENAI, OPENAI_COMPATIBLE_MODELS }
    enum Operation { AI_GENERATE, AI_STREAM, AGENT_MODEL, OCR_RECOGNIZE, MANAGED_FUNCTION_AI, AI_LIST_MODELS }

    record Route(Long id, long revision, MetadataOwner owner, Protocol protocol, String code, URI endpoint) {
        public Route {
            if (id == null || id < 1 || revision < 1 || code == null
                    || !code.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}")) throw new IllegalArgumentException("HTTP_PROVIDER_INVALID");
            Objects.requireNonNull(owner);
            Objects.requireNonNull(protocol);
            endpoint = canonicalEndpoint(protocol, endpoint);
        }

        public static URI canonicalEndpoint(URI value) {
            return canonicalEndpoint(Protocol.OPENAI_COMPATIBLE, value);
        }

        public static URI canonicalEndpoint(Protocol protocol, URI value) {
            if (value == null || value.toASCIIString().length() > 2048 || value.getScheme() == null || value.getHost() == null || value.getRawUserInfo() != null
                    || value.getRawFragment() != null
                    || !value.equals(value.normalize()) || value.getPort() == 0 || value.getPort() > 65535) {
                throw new IllegalArgumentException("HTTP_PROVIDER_ENDPOINT_INVALID");
            }
            String scheme = value.getScheme().toLowerCase(java.util.Locale.ROOT);
            String host = value.getHost().toLowerCase(java.util.Locale.ROOT);
            if (!"https".equals(scheme) && !("http".equals(scheme)
                    && ("127.0.0.1".equals(host) || "[::1]".equals(host)))) {
                throw new IllegalArgumentException("HTTP_PROVIDER_ENDPOINT_INVALID");
            }
            int port = value.getPort();
            String authority = port == -1 || "https".equals(scheme) && port == 443 || "http".equals(scheme) && port == 80
                    ? host : host + ":" + port;
            String path = value.getRawPath().isEmpty() ? "/" : value.getRawPath();
            String query = value.getRawQuery();
            if (query != null && (protocol != Protocol.CUSTOM_OCR || !"https".equals(scheme) || !publicOcrQuery(query))) {
                throw new IllegalArgumentException("HTTP_PROVIDER_ENDPOINT_INVALID");
            }
            return URI.create(URI.create(scheme + "://" + authority + path + (query == null ? "" : "?" + query)).toASCIIString());
        }

        private static boolean publicOcrQuery(String query) {
            var names = new java.util.HashSet<String>();
            for (String field : query.split("&", -1)) {
                var pair = field.split("=", -1);
                if (pair.length != 2 || !java.util.Set.of("api-version", "version", "model", "region", "language", "format", "deployment").contains(pair[0])
                        || !names.add(pair[0]) || !pair[1].matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) return false;
            }
            return true;
        }
    }

    record Selection(Long id, long revision, Protocol protocol, String code, URI endpoint) {
        public Selection {
            if (id == null || id < 1 || revision < 1 || code == null || code.isBlank()) throw new Denied();
            endpoint = Route.canonicalEndpoint(protocol, endpoint);
        }

        public String fingerprint(String predecessor) {
            return io.saasforge.common.crypto.Sha256Digests.framed(predecessor, id.toString(),
                    Long.toString(revision), endpoint.toASCIIString());
        }

        public Route resolve(ProviderHttpCredentials credentials) {
            return credentials.requireRoute(id, revision, protocol, code, endpoint);
        }

        public boolean matches(Route route) {
            return id.equals(route.id()) && revision == route.revision() && protocol == route.protocol()
                    && code.equals(route.code()) && endpoint.equals(route.endpoint());
        }
    }

    /** Implementations are issued by owners after claiming their persisted attempt. */
    interface Attempt {
        Long sourceAppId();
        Long tenantId();
        Instant deadline();
    }

    record Request(Route route, Attempt attempt, Operation operation, String profile, String target, Duration timeout) {
        public Request {
            Objects.requireNonNull(route);
            Objects.requireNonNull(operation);
            Objects.requireNonNull(target);
            Objects.requireNonNull(timeout);
        }
    }

    interface Lease {
        Duration remaining();
        /** The final revalidation and durable dispatch commit precede materialization of this header. */
        String dispatch(URI endpoint, BooleanSupplier cancelled);
        void requireNoEcho(String response);
        default void delta(String value, java.util.function.Consumer<String> listener) {
            requireNoEcho(value);
            listener.accept(value);
        }
        default void finishDeltas(java.util.function.Consumer<String> listener) { }
        void returned();
    }

    default java.net.http.HttpClient httpClient() {
        return java.net.http.HttpClient.newBuilder()
                .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
                .proxy(java.net.http.HttpClient.Builder.NO_PROXY).build();
    }

    default void requireAnonymousOcrDeployment() { }

    Route requireRoute(Long id, long revision, Protocol protocol, String code, URI endpoint);

    default String deploymentRevision(Selection selection, String predecessor, Long sourceAppId, Long tenantId) {
        return selection.fingerprint(predecessor);
    }

    /** Agent release admission requires the actual SDK target to be usable by the source App and tenant. */
    default String agentDeploymentRevision(Selection selection, String predecessor, Long sourceAppId, Long tenantId) {
        throw new Denied();
    }

    <T> T use(Request request, Function<Lease, T> action);

    final class Echo extends RuntimeException {
        public Echo() { super("HTTP_PROVIDER_CREDENTIAL_ECHO"); }
    }

    final class Denied extends RuntimeException {
        public Denied() { super("HTTP_PROVIDER_CREDENTIAL_DENIED"); }
    }
}
