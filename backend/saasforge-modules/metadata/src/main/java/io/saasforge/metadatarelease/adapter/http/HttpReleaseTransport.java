package io.saasforge.metadatarelease.adapter.http;

import io.saasforge.common.http.BoundedDnsLookup;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.common.http.PublicNetworkAddress;
import io.saasforge.metadatarelease.core.ReleaseAttachmentStreams;
import io.saasforge.metadatarelease.core.ReleaseBundleService;
import io.saasforge.metadatarelease.core.ReleasePromotionService.Publication;
import io.saasforge.metadatarelease.core.ReleaseTargetIdentityConflictException;
import io.saasforge.metadatarelease.core.ReleaseTargetRejectedException;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository.TargetRecord;
import io.saasforge.metadatarelease.port.ReleaseTransportPort;
import io.saasforge.metadatarelease.port.ReleaseReceiverProtocol;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public final class HttpReleaseTransport implements ReleaseTransportPort {

    private static final int MAX_RESPONSE_BYTES = 64 * 1024;

    private static final Set<String> ENVELOPE_FIELDS = Set.of(
            "success", "code", "message", "data", "details", "traceId");
    private static final Set<String> RECEIPT_FIELDS = Set.of(
            "targetEnvironmentId", "installationId", "state", "targetAppCode", "requestKey", "bundleDigest");
    private static final Set<String> IDENTITY_FIELDS = Set.of(
            "targetEnvironmentId", "targetAppCode");
    private static final Set<String> ATTACHMENT_FIELDS = Set.of("artifactDigest","logicalKey","checksumSha256","fileId","fileCode","state");

    private final RequestAuthority authority;
    private final ObjectMapper objectMapper;
    private final BoundedPinnedHttpTransport http;
    private final Duration connectTimeout;
    private final Duration requestTimeout;
    private final int maxBundleBytes;
    private final boolean allowLoopbackHttp;
    private final DnsLookup dns;

    public HttpReleaseTransport(RequestAuthority authority, Duration connectTimeout, Duration requestTimeout,
            int maxBundleBytes, boolean allowLoopbackHttp) {
        this(authority, new BoundedPinnedHttpTransport(), connectTimeout, requestTimeout, maxBundleBytes, allowLoopbackHttp);
    }

    public HttpReleaseTransport(RequestAuthority authority, BoundedPinnedHttpTransport http, Duration connectTimeout,
            Duration requestTimeout, int maxBundleBytes, boolean allowLoopbackHttp) {
        this(authority, http, connectTimeout, requestTimeout, maxBundleBytes, allowLoopbackHttp, BoundedDnsLookup::resolve);
    }

    public HttpReleaseTransport(RequestAuthority authority, BoundedPinnedHttpTransport http, Duration connectTimeout,
            Duration requestTimeout, int maxBundleBytes, boolean allowLoopbackHttp, DnsLookup dns) {
        this.authority = Objects.requireNonNull(authority);
        this.dns = Objects.requireNonNull(dns);
        this.http = Objects.requireNonNull(http);
        this.objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild()
                .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
        this.connectTimeout = requireDuration(connectTimeout, "connectTimeout");
        this.requestTimeout = requireDuration(requestTimeout, "requestTimeout");
        if (maxBundleBytes <= 0 || maxBundleBytes > ReleaseBundleService.MAX_UNCOMPRESSED_BYTES) {
            throw new IllegalArgumentException("maxBundleBytes is out of range");
        }
        this.maxBundleBytes = maxBundleBytes;
        this.allowLoopbackHttp = allowLoopbackHttp;
    }

    @Override
    public TargetIdentity identify(Execution execution) {
        return identify(execution, new Peer());
    }

    private TargetIdentity identify(Execution execution, Peer peer) {
        var response = send(execution, Request.identity(execution.target()), peer, new byte[0], 1, null);
        if (!ReleaseReceiverProtocol.VERSION.equals(response.headers().get("x-metadata-release-protocol"))) {
            throw new IllegalStateException("METADATA_RELEASE_RECEIVER_PROTOCOL_UNSUPPORTED");
        }
        try {
            JsonNode envelope = objectMapper.readTree(response.body());
            requireObject(envelope, ENVELOPE_FIELDS, "METADATA_RELEASE_TARGET_IDENTITY_INVALID");
            if (!envelope.path("success").asBoolean(false)) throw targetRejected(response, null);
            JsonNode data = envelope.get("data");
            requireObject(data, IDENTITY_FIELDS, "METADATA_RELEASE_TARGET_IDENTITY_INVALID");
            return new TargetIdentity(requiredText(data, "targetEnvironmentId"), requiredText(data, "targetAppCode"));
        } catch (JacksonException | IllegalArgumentException invalid) {
            throw new IllegalStateException("METADATA_RELEASE_TARGET_IDENTITY_INVALID");
        }
    }

    @Override
    public Receipt push(Execution execution, ReleaseBundle bundle, String idempotencyKey) {
        Objects.requireNonNull(bundle, "bundle");
        if (execution instanceof Publication publication && !publication.authorizesBundle(bundle)) throw invalidPermit();
        var request = Request.push(execution.target(), idempotencyKey);
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(bundle);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("METADATA_RELEASE_BUNDLE_JSON_INVALID");
        }
        if (body.length > maxBundleBytes) {
            throw new IllegalArgumentException("METADATA_RELEASE_BUNDLE_SIZE_EXCEEDED");
        }
        var peer = verifyIdentity(execution);
        try {
            return parse(execution.target(), idempotencyKey, send(execution, request, peer, body, maxBundleBytes, "application/json"));
        } catch (UncertainDeliveryException | ReceiptLookupRequired uncertain) {
            return lookup(execution, idempotencyKey);
        }
    }

    @Override
    public Receipt lookup(Execution execution, String idempotencyKey) {
        var request = Request.lookup(execution.target(), idempotencyKey);
        var peer = verifyIdentity(execution);
        return parse(execution.target(), idempotencyKey, send(execution, request, peer, new byte[0], 1, null));
    }

    @Override
    public AttachmentReceipt pushAttachment(Execution execution, Long installationId, ArtifactRef source,
            PortableAttachment descriptor, InputStream content, int maxBytes) {
        Objects.requireNonNull(source, "source");
        if (execution instanceof Publication publication && !publication.authorizesAttachment(source, descriptor)) throw invalidPermit();
        byte[] bytes = ReleaseAttachmentStreams.readExact(content, descriptor, maxBytes);
        var request = Request.attachment(execution.target(), installationId, source.portableDigest(), descriptor.logicalKey());
        var peer = verifyIdentity(execution);
        var response = send(execution, request, peer, bytes, maxBytes, "application/octet-stream");
        try {
            var envelope = objectMapper.readTree(response.body());
            requireObject(envelope, ENVELOPE_FIELDS, "METADATA_RELEASE_TARGET_RESPONSE_INVALID");
            if (!envelope.path("success").asBoolean(false)) throw targetRejected(response, null);
            var data = envelope.get("data");
            requireObject(data, ATTACHMENT_FIELDS, "METADATA_RELEASE_ATTACHMENT_RECEIPT_INVALID");
            var receipt = new AttachmentReceipt(requiredText(data, "artifactDigest"), requiredText(data, "logicalKey"),
                    requiredText(data, "checksumSha256"), positiveLong(data, "fileId"), requiredText(data, "fileCode"),
                    requiredText(data, "state"));
            if (!receipt.artifactDigest().equals(source.portableDigest()) || !receipt.logicalKey().equals(descriptor.logicalKey())
                    || !receipt.checksumSha256().equals(descriptor.checksumSha256())) {
                throw new IllegalStateException("METADATA_RELEASE_ATTACHMENT_RECEIPT_MISMATCH");
            }
            return receipt;
        } catch (JacksonException | IllegalArgumentException invalid) {
            throw new IllegalStateException("METADATA_RELEASE_ATTACHMENT_RECEIPT_INVALID");
        }
    }

    private Peer verifyIdentity(Execution execution) {
        var peer = new Peer();
        TargetIdentity identity = identify(execution, peer);
        if (!execution.target().targetEnvironmentId().equals(identity.targetEnvironmentId())) {
            throw ReleaseTargetIdentityConflictException.environmentMismatch();
        }
        if (!execution.target().targetAppCode().equals(identity.targetAppCode())) {
            throw ReleaseTargetIdentityConflictException.appMismatch();
        }
        return peer;
    }

    private BoundedPinnedHttpTransport.Response send(Execution execution, Request request, Peer peer,
            byte[] body, int maxBytes, String contentType) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("RELEASE_PROMOTION_EXTERNAL_IO_IN_TRANSACTION");
        }
        URI base = execution.target().serviceBaseUri();
        validateBaseUri(base, allowLoopbackHttp);
        if (!request.matches(execution.target())) throw new IllegalArgumentException("METADATA_RELEASE_TARGET_URL_INVALID");
        var dispatched = new AtomicReference<BoundedPinnedHttpTransport.Response>();
        var used = new AtomicBoolean();
        Thread caller = Thread.currentThread();
        try {
            var authorized = authority.send(execution, request, requestTimeout, (key, confirm, remaining) -> {
                if (Thread.currentThread() != caller || !used.compareAndSet(false, true) || confirm == null || remaining == null) {
                    throw invalidPermit();
                }
                var response = sendAuthorized(execution.target(), request, peer, key, confirm, remaining, body, maxBytes, contentType);
                dispatched.set(response);
                return response;
            });
            if (authorized == null || dispatched.get() != authorized) throw invalidPermit();
            return authorized;
        } finally {
            used.set(true);
        }
    }

    private BoundedPinnedHttpTransport.Response sendAuthorized(TargetRecord target, Request request, Peer peer, String key,
            Runnable confirm, Supplier<Duration> remaining, byte[] body, int maxBytes, String contentType) {
        if (key == null || key.isBlank() || !key.equals(key.trim()) || key.length() > 4096
                || key.chars().anyMatch(character -> character < 32 || character > 126)) {
            throw new IllegalStateException("METADATA_RELEASE_TARGET_CREDENTIAL_UNAVAILABLE");
        }
        Duration available = remaining.get();
        if (available == null || available.isNegative() || available.isZero()) {
            throw new IllegalStateException("METADATA_RELEASE_TARGET_PERMIT_EXPIRED");
        }
        if (peer.addresses == null) {
            peer.addresses = approvedAddresses(target.serviceBaseUri(), allowLoopbackHttp, shorter(connectTimeout, available), dns);
        }
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        headers.put("X-Api-Key", key);
        if (request.operation() != Operation.IDENTITY) {
            headers.put(ReleaseReceiverProtocol.VERSION_HEADER, ReleaseReceiverProtocol.VERSION);
            headers.put(ReleaseReceiverProtocol.ENVIRONMENT_HEADER, ReleaseReceiverProtocol.destinationHeader(target.targetEnvironmentId()));
            headers.put(ReleaseReceiverProtocol.APP_HEADER, ReleaseReceiverProtocol.destinationHeader(target.targetAppCode()));
        }
        if (contentType != null) headers.put("Content-Type", contentType);
        if (request.operation() == Operation.PUSH) headers.put("Idempotency-Key", request.idempotencyKey());
        Duration timeout = shorter(Objects.requireNonNull(remaining.get()), requestTimeout);
        if (timeout.isNegative() || timeout.isZero()) throw new IllegalStateException("METADATA_RELEASE_TARGET_PERMIT_EXPIRED");
        var outbound = new BoundedPinnedHttpTransport.Request(request.endpoint(), peer.addresses, headers,
                new byte[0], timeout, MAX_RESPONSE_BYTES, Set.of("x-metadata-release-protocol"));
        BoundedPinnedHttpTransport.Response response;
        try {
            response = http.sendBounded(request.method(), outbound, body, maxBytes, shorter(connectTimeout, timeout), confirm);
        } catch (BoundedPinnedHttpTransport.Failure failure) {
            if ("HTTP_RESPONSE_TOO_LARGE".equals(failure.getMessage())) {
                throw new IllegalStateException("METADATA_RELEASE_TARGET_RESPONSE_TOO_LARGE");
            }
            throw new UncertainDeliveryException();
        }
        if (response.status() >= 300 && response.status() < 400) {
            throw new IllegalStateException("METADATA_RELEASE_TARGET_REDIRECT_REJECTED");
        }
        if (response.status() < 200 || response.status() >= 300) throw targetRejected(response, key);
        rejectCredentialEcho(response, key);
        return response;
    }

    private void rejectCredentialEcho(BoundedPinnedHttpTransport.Response response, String key) {
        try {
            var envelope = objectMapper.readTree(response.body());
            if (envelope == null) return;
            var data = envelope.path("data");
            if (echoesKey(envelope.path("traceId"), key) || echoesKey(data.path("fileCode"), key)
                    || echoesKey(data.path("targetEnvironmentId"), key) || echoesKey(data.path("targetAppCode"), key)) {
                throw new IllegalStateException("METADATA_RELEASE_TARGET_RESPONSE_INVALID");
            }
        } catch (JacksonException invalid) {
            // Operation-specific parsing reports invalid protocol responses with a stable public code.
        }
    }

    private static boolean echoesKey(JsonNode node, String key) {
        String value = node.textValue();
        return value != null && (value.equals(key) || key.length() >= 8 && value.contains(key));
    }

    private static Duration shorter(Duration first, Duration second) { return first.compareTo(second) < 0 ? first : second; }

    private static IllegalStateException invalidPermit() {
        return new IllegalStateException("METADATA_RELEASE_TARGET_PERMIT_INVALID");
    }

    public static List<InetAddress> approvedAddresses(URI base, boolean allowLoopbackHttp, Duration timeout, DnsLookup dns) {
        validateBaseUri(base, allowLoopbackHttp);
        try {
            List<InetAddress> addresses = dns.resolve(base.getHost(), timeout);
            boolean local = allowLoopbackHttp && loopback(base.getHost());
            if (addresses.isEmpty() || !addresses.stream().allMatch(local ? InetAddress::isLoopbackAddress : PublicNetworkAddress::isPublicAddress)) {
                throw new IllegalArgumentException("METADATA_RELEASE_TARGET_NETWORK_DENIED");
            }
            return List.of(addresses.getFirst());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("METADATA_RELEASE_TARGET_DNS_UNAVAILABLE");
        } catch (IllegalArgumentException denied) {
            throw denied;
        } catch (Exception unavailable) {
            throw new IllegalStateException("METADATA_RELEASE_TARGET_DNS_UNAVAILABLE");
        }
    }

    public static void validateBaseUri(URI uri, boolean allowLoopbackHttp) {
        Objects.requireNonNull(uri, "serviceBaseUri");
        if (!uri.isAbsolute() || uri.getHost() == null || uri.getUserInfo() != null || uri.getRawQuery() != null
                || uri.getFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535) {
            throw new IllegalArgumentException("METADATA_RELEASE_TARGET_URL_INVALID");
        }
        if ("https".equalsIgnoreCase(uri.getScheme())) {
            HttpsOrigins.canonical(uri);
        } else if (!allowLoopbackHttp || !"http".equalsIgnoreCase(uri.getScheme()) || !loopback(uri.getHost())) {
            throw new IllegalArgumentException("METADATA_RELEASE_TARGET_HTTPS_REQUIRED");
        }
    }

    private ReleaseTargetRejectedException targetRejected(BoundedPinnedHttpTransport.Response response, String apiKey) {
        if (response.body().length <= 64 * 1024) {
            try {
                JsonNode envelope = objectMapper.readTree(response.body());
                if (envelope != null && envelope.isObject()
                        && envelope.path("success").isBoolean()
                        && !envelope.path("success").booleanValue()) {
                    String traceId = envelope.path("traceId").textValue();
                    return ReleaseTargetRejectedException.fromResponse(response.status(), envelope.path("code").textValue(),
                            envelope.path("message").textValue(),
                            apiKey != null && echoesKey(envelope.path("traceId"), apiKey) ? null : traceId);
                }
            } catch (JacksonException ignored) {
                // Gateways may return non-JSON errors; never expose their raw response content.
            }
        }
        return ReleaseTargetRejectedException.fromResponse(response.status(), null, null, null);
    }

    private Receipt parse(TargetRecord target, String requestKey, BoundedPinnedHttpTransport.Response response) {
        if (response.body().length > 64 * 1024) {
            throw new IllegalStateException("METADATA_RELEASE_TARGET_RESPONSE_TOO_LARGE");
        }
        try {
            JsonNode envelope = objectMapper.readTree(response.body());
            requireObject(envelope, ENVELOPE_FIELDS, "METADATA_RELEASE_TARGET_RESPONSE_INVALID");
            if (!envelope.path("success").asBoolean(false)) {
                throw targetRejected(response, null);
            }
            JsonNode data = envelope.get("data");
            requireObject(data, RECEIPT_FIELDS, "METADATA_RELEASE_TARGET_RECEIPT_INVALID");
            Receipt receipt = new Receipt(
                    requiredText(data, "targetEnvironmentId"),
                    positiveLong(data, "installationId"),
                    InstallationState.valueOf(requiredText(data, "state")),
                    new ReceiptProof(requiredText(data, "targetAppCode"), requiredText(data, "requestKey"),
                            requiredText(data, "bundleDigest")));
            if (!target.targetEnvironmentId().equals(receipt.targetEnvironmentId())) {
                throw ReleaseTargetIdentityConflictException.environmentMismatch();
            }
            if (!target.targetAppCode().equals(receipt.proof().targetAppCode())
                    || !requestKey.equals(receipt.proof().requestKey())) throw new IllegalArgumentException();
            return receipt;
        } catch (JacksonException | IllegalArgumentException exception) {
            throw new IllegalStateException("METADATA_RELEASE_TARGET_RESPONSE_INVALID");
        }
    }

    private static void requireObject(JsonNode node, Set<String> allowed, String code) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException(code);
        }
        Iterator<String> fields = node.propertyNames().iterator();
        while (fields.hasNext()) {
            if (!allowed.contains(fields.next())) {
                throw new IllegalArgumentException(code);
            }
        }
    }

    private static String requiredText(JsonNode node, String field) {
        String value = node.path(field).textValue();
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException("METADATA_RELEASE_TARGET_RECEIPT_INVALID");
        }
        return value;
    }

    private static Long positiveLong(JsonNode node, String field) {
        try {
            String text = requiredText(node, field);
            if (!text.matches("[1-9][0-9]{0,18}")) throw new NumberFormatException("not canonical");
            long value = Long.parseLong(text);
            if (value <= 0) {
                throw new NumberFormatException("not positive");
            }
            return value;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("METADATA_RELEASE_TARGET_RECEIPT_INVALID", exception);
        }
    }

    private static Duration requireDuration(Duration value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static boolean loopback(String host) {
        return "localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host)
                || "::1".equals(host)
                || "[::1]".equals(host);
    }

    private static final class Peer {
        private List<InetAddress> addresses;
    }

    @FunctionalInterface
    public interface DnsLookup {
        List<InetAddress> resolve(String host, Duration timeout) throws Exception;
    }

    @FunctionalInterface
    public interface RequestAuthority {
        BoundedPinnedHttpTransport.Response send(Execution execution, Request request, Duration timeout, AuthorizedSend send);
    }

    /** Only invoked within the exact request's managed lease, with a final dispatch check before any socket opens. */
    @FunctionalInterface
    public interface AuthorizedSend {
        BoundedPinnedHttpTransport.Response send(String apiKey, Runnable confirmDispatch, Supplier<Duration> remaining);
    }

    private static final class UncertainDeliveryException extends RuntimeException {
        private UncertainDeliveryException() {
            super("METADATA_RELEASE_TARGET_DELIVERY_UNCERTAIN");
        }
    }
}
