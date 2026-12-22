package io.saasforge.sandbox.opensandbox;

import com.alibaba.opensandbox.sandbox.Sandbox;
import com.alibaba.opensandbox.sandbox.SandboxManager;
import com.alibaba.opensandbox.sandbox.config.ConnectionConfig;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.SandboxEndpoint;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.SandboxFilter;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.SandboxInfo;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.SandboxMetrics;
import com.alibaba.opensandbox.sandbox.domain.models.sandboxes.SnapshotInfo;
import com.alibaba.opensandbox.sandbox.domain.exceptions.InvalidArgumentException;
import com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxApiException;
import com.alibaba.opensandbox.sandbox.transport.RetryPolicy;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec.OpenSandboxBinding;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort;
import io.saasforge.sandbox.port.SandboxProviderCredentialReference;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;

import java.time.Clock;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

public final class OpenSandboxSdkAdapter {

    public static final Duration MAX_PHYSICAL_TTL = Duration.ofHours(24);

    private final Optional<SandboxProviderCredentialPort> credentialPort;
    private final GatewayFactory gatewayFactory;
    private final OfficialGatewayFactory officialGatewayFactory;
    private final Function<String, String> environmentLookup;
    private final Clock clock;

    public OpenSandboxSdkAdapter(Optional<SandboxProviderCredentialPort> credentialPort) {
        this(credentialPort, Clock.systemUTC());
    }

    OpenSandboxSdkAdapter(Optional<SandboxProviderCredentialPort> credentialPort, Clock clock) {
        this.credentialPort = Objects.requireNonNull(credentialPort);
        this.gatewayFactory = null;
        this.officialGatewayFactory = null;
        this.environmentLookup = System::getenv;
        this.clock = Objects.requireNonNull(clock);
    }

    OpenSandboxSdkAdapter(
            Optional<SandboxProviderCredentialPort> credentialPort,
            OfficialGatewayFactory officialGatewayFactory,
            Function<String, String> environmentLookup
    ) {
        this.credentialPort = Objects.requireNonNull(credentialPort, "credentialPort must not be null");
        this.gatewayFactory = null;
        this.officialGatewayFactory = Objects.requireNonNull(
                officialGatewayFactory,
                "officialGatewayFactory must not be null");
        this.environmentLookup = Objects.requireNonNull(environmentLookup, "environmentLookup must not be null");
        this.clock = Clock.systemUTC();
    }

    OpenSandboxSdkAdapter(GatewayFactory gatewayFactory) {
        this.credentialPort = Optional.empty();
        this.gatewayFactory = Objects.requireNonNull(gatewayFactory, "gatewayFactory must not be null");
        this.officialGatewayFactory = null;
        this.environmentLookup = ignored -> null;
        this.clock = Clock.systemUTC();
    }

    public RemoteSandbox create(SandboxRuntimeScope scope, OpenSandboxBinding binding, CreateSpec spec) {
        return create(new Access(scope, null), binding, spec);
    }

    public RemoteSandbox create(SandboxProviderRequestContext request, OpenSandboxBinding binding, CreateSpec spec) {
        return create(new Access(request.scope(), request), binding, spec);
    }

    private RemoteSandbox create(Access access, OpenSandboxBinding binding, CreateSpec spec) {
        try {
            return withGateway(access, binding, "opensandbox-create", gateway -> gateway.create(binding, spec));
        } catch (OpenSandboxAcceptanceUnknownException exception) {
            throw exception;
        } catch (InvalidArgumentException | SandboxApiException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new OpenSandboxAcceptanceUnknownException("OpenSandbox create acceptance is unknown", exception);
        }
    }

    public Optional<RemoteSandbox> reconcileCreate(
            SandboxRuntimeScope scope,
            OpenSandboxBinding binding,
            Map<String, String> expectedMetadata
    ) {
        return reconcileCreate(new Access(scope, null), binding, expectedMetadata);
    }

    public Optional<RemoteSandbox> reconcileCreate(
            SandboxProviderRequestContext request,
            OpenSandboxBinding binding,
            Map<String, String> expectedMetadata
    ) {
        return reconcileCreate(new Access(request.scope(), request), binding, expectedMetadata);
    }

    private Optional<RemoteSandbox> reconcileCreate(
            Access access,
            OpenSandboxBinding binding,
            Map<String, String> expectedMetadata
    ) {
        List<RemoteSandbox> exact = withGateway(access, binding, "opensandbox-list", gateway ->
                gateway.list(expectedMetadata).stream()
                        .filter(candidate -> exactMatch(candidate, binding, expectedMetadata))
                        .toList());
        if (exact.size() > 1) {
            throw new SandboxProtocolException("OpenSandbox create reconciliation is ambiguous");
        }
        return exact.stream().findFirst();
    }

    public RemoteSandbox inspect(SandboxRuntimeScope scope, OpenSandboxBinding binding, String sandboxId) {
        return inspect(new Access(scope, null), binding, sandboxId);
    }

    public RemoteSandbox inspect(SandboxProviderRequestContext request, OpenSandboxBinding binding, String sandboxId) {
        return inspect(new Access(request.scope(), request), binding, sandboxId);
    }

    private RemoteSandbox inspect(Access access, OpenSandboxBinding binding, String sandboxId) {
        return withGateway(access, binding, "opensandbox-inspect", gateway -> gateway.inspect(sandboxId));
    }

    public List<RemoteSandbox> list(
            SandboxRuntimeScope scope,
            OpenSandboxBinding binding,
            Map<String, String> metadata
    ) {
        return list(new Access(scope, null), binding, metadata);
    }

    public List<RemoteSandbox> list(
            SandboxProviderRequestContext request,
            OpenSandboxBinding binding,
            Map<String, String> metadata
    ) {
        return list(new Access(request.scope(), request), binding, metadata);
    }

    private List<RemoteSandbox> list(
            Access access,
            OpenSandboxBinding binding,
            Map<String, String> metadata
    ) {
        return withGateway(access, binding, "opensandbox-list", gateway -> gateway.list(metadata));
    }

    public RemoteSandbox renew(
            SandboxRuntimeScope scope,
            OpenSandboxBinding binding,
            String sandboxId,
            Duration ttl
    ) {
        return renew(new Access(scope, null), binding, sandboxId, ttl);
    }

    public RemoteSandbox renew(
            SandboxProviderRequestContext request,
            OpenSandboxBinding binding,
            String sandboxId,
            Duration ttl
    ) {
        return renew(new Access(request.scope(), request), binding, sandboxId, ttl);
    }

    private RemoteSandbox renew(
            Access access,
            OpenSandboxBinding binding,
            String sandboxId,
            Duration ttl
    ) {
        return withGateway(access, binding, "opensandbox-renew", gateway ->
                gateway.renew(sandboxId, physicalTtl(ttl)));
    }

    public void pause(SandboxRuntimeScope scope, OpenSandboxBinding binding, String sandboxId) {
        pause(new Access(scope, null), binding, sandboxId);
    }

    public void pause(SandboxProviderRequestContext request, OpenSandboxBinding binding, String sandboxId) {
        pause(new Access(request.scope(), request), binding, sandboxId);
    }

    private void pause(Access access, OpenSandboxBinding binding, String sandboxId) {
        withGateway(access, binding, "opensandbox-pause", gateway -> {
            gateway.pause(sandboxId);
            return null;
        });
    }

    public void resume(SandboxRuntimeScope scope, OpenSandboxBinding binding, String sandboxId) {
        resume(new Access(scope, null), binding, sandboxId);
    }

    public void resume(SandboxProviderRequestContext request, OpenSandboxBinding binding, String sandboxId) {
        resume(new Access(request.scope(), request), binding, sandboxId);
    }

    private void resume(Access access, OpenSandboxBinding binding, String sandboxId) {
        withGateway(access, binding, "opensandbox-resume", gateway -> {
            if (gateway instanceof OpenSandboxPinnedControlPlane pinned) pinned.resumeAndWait(binding, sandboxId);
            else gateway.resume(sandboxId);
            return null;
        });
    }

    public void kill(SandboxRuntimeScope scope, OpenSandboxBinding binding, String sandboxId) {
        kill(new Access(scope, null), binding, sandboxId);
    }

    public void kill(SandboxProviderRequestContext request, OpenSandboxBinding binding, String sandboxId) {
        kill(new Access(request.scope(), request), binding, sandboxId);
    }

    private void kill(Access access, OpenSandboxBinding binding, String sandboxId) {
        withGateway(access, binding, "opensandbox-kill", gateway -> {
            gateway.kill(sandboxId);
            return null;
        });
    }

    public RemoteSnapshot createSnapshot(
            SandboxRuntimeScope scope,
            OpenSandboxBinding binding,
            String sandboxId,
            String name
    ) {
        return createSnapshot(new Access(scope, null), binding, sandboxId, name);
    }

    public RemoteSnapshot createSnapshot(
            SandboxProviderRequestContext request,
            OpenSandboxBinding binding,
            String sandboxId,
            String name
    ) {
        return createSnapshot(new Access(request.scope(), request), binding, sandboxId, name);
    }

    private RemoteSnapshot createSnapshot(
            Access access,
            OpenSandboxBinding binding,
            String sandboxId,
            String name
    ) {
        return withGateway(access, binding, "opensandbox-snapshot", gateway -> gateway.createSnapshot(sandboxId, name));
    }

    public RemoteEndpoint signedEndpoint(
            SandboxRuntimeScope scope,
            OpenSandboxBinding binding,
            String sandboxId,
            Duration ttl
    ) {
        return signedEndpoint(new Access(scope, null), binding, sandboxId, ttl);
    }

    public RemoteEndpoint signedEndpoint(
            SandboxProviderRequestContext request,
            OpenSandboxBinding binding,
            String sandboxId,
            Duration ttl
    ) {
        return signedEndpoint(new Access(request.scope(), request), binding, sandboxId, ttl);
    }

    private RemoteEndpoint signedEndpoint(
            Access access,
            OpenSandboxBinding binding,
            String sandboxId,
            Duration ttl
    ) {
        return withGateway(access, binding, "opensandbox-endpoint", gateway -> {
            if (gateway instanceof OpenSandboxPinnedControlPlane pinned && localDocker(binding)) {
                return pinned.endpoint(sandboxId, binding.runtimePort(), null);
            }
            return gateway.signedEndpoint(sandboxId, binding.runtimePort(), ttl);
        });
    }

    public RemoteMetrics metrics(SandboxRuntimeScope scope, OpenSandboxBinding binding, String sandboxId) {
        return metrics(new Access(scope, null), binding, sandboxId);
    }

    public RemoteMetrics metrics(SandboxProviderRequestContext request, OpenSandboxBinding binding, String sandboxId) {
        return metrics(new Access(request.scope(), request), binding, sandboxId);
    }

    private RemoteMetrics metrics(Access access, OpenSandboxBinding binding, String sandboxId) {
        return withGateway(access, binding, "opensandbox-metrics", gateway -> gateway.metrics(sandboxId));
    }

    public static Duration physicalTtl(Duration logicalTtl) {
        Objects.requireNonNull(logicalTtl, "logicalTtl must not be null");
        if (logicalTtl.isZero() || logicalTtl.isNegative()) {
            throw new IllegalArgumentException("logicalTtl must be positive");
        }
        return logicalTtl.compareTo(MAX_PHYSICAL_TTL) > 0 ? MAX_PHYSICAL_TTL : logicalTtl;
    }

    static long signedEndpointExpiresAt(Duration ttl, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return now.plus(physicalTtl(ttl)).getEpochSecond();
    }

    static ConnectionConfig connectionConfig(
            OpenSandboxBinding binding,
            Optional<String> apiKey,
            Function<String, String> environmentLookup
    ) {
        Objects.requireNonNull(apiKey, "apiKey must not be null");
        Objects.requireNonNull(environmentLookup, "environmentLookup must not be null");
        if (binding.authMode() == OpenSandboxControlAuthMode.NONE) {
            String fallback = environmentLookup.apply("OPEN_SANDBOX_API_KEY");
            if (fallback != null && !fallback.isBlank()) {
                throw new IllegalStateException(
                        "OPEN_SANDBOX_API_KEY must be unset when OpenSandbox authMode is NONE"
                );
            }
        }
        URI endpoint = binding.apiBaseUri();
        String authority = endpoint.getRawAuthority();
        String path = endpoint.getRawPath();
        if (path != null && !path.isBlank() && !"/".equals(path)) {
            authority += path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        }
        var builder = ConnectionConfig.builder()
                .domain(authority)
                .protocol(endpoint.getScheme().toLowerCase(java.util.Locale.ROOT))
                .requestTimeout(Duration.ofSeconds(30))
                .retryPolicy(RetryPolicy.disabled())
                .disableMetrics(true);
        // SDK 1.0.19 falls back to OPEN_SANDBOX_API_KEY when no explicit key is supplied.
        // A NONE-mode application deployment therefore must not export that process-wide variable.
        apiKey.ifPresent(builder::apiKey);
        return builder.build();
    }

    static URI sdkBaseUri(URI endpoint) {
        String path = URI.create(endpoint.toASCIIString()).getRawPath();
        if (path.toLowerCase(java.util.Locale.ROOT).matches(".*%(2f|5c).*")) {
            throw new IllegalArgumentException("OpenSandbox control path contains an encoded separator");
        }
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        if (!path.endsWith("/v1")) {
            path += "/v1";
        }
        String scheme = endpoint.getScheme().toLowerCase(java.util.Locale.ROOT);
        var sdk = okhttp3.HttpUrl.get(scheme + "://" + endpoint.getRawAuthority() + path);
        if (!path.equals(sdk.encodedPath())) {
            throw new IllegalArgumentException("OpenSandbox control path would change in the SDK");
        }
        return sdk.uri();
    }

    static URI endpointUri(String endpoint, String defaultScheme) {
        String value = requireText(endpoint, "endpoint");
        String scheme = requireText(defaultScheme, "defaultScheme");
        return URI.create(value.contains("://") ? value : scheme + "://" + value);
    }

    private record Access(SandboxRuntimeScope scope, SandboxProviderRequestContext request) { }

    private <T> T withGateway(
            Access access,
            OpenSandboxBinding binding,
            String purpose,
            Function<Gateway, T> action
    ) {
        Objects.requireNonNull(access.scope(), "scope must not be null");
        Objects.requireNonNull(binding, "binding must not be null");
        Objects.requireNonNull(action, "action must not be null");
        if (gatewayFactory != null) {
            try (Gateway gateway = gatewayFactory.open(access.scope(), binding, purpose)) {
                return action.apply(gateway);
            }
        }
        if (officialGatewayFactory == null && access.request() != null) {
            var request = access.request();
            var target = OpenSandboxProviderBindingCodec.controlTarget(binding.apiBaseUri(), binding.runtimeProfile(),
                    binding.runtimeImageDigest(), binding.runtimePort(), binding.namespace());
            var reference = binding.authMode() == OpenSandboxControlAuthMode.API_KEY
                    ? new SandboxProviderCredentialReference(binding.credentialReference()) : null;
            try (Gateway gateway = new OpenSandboxPinnedControlPlane(target.endpoint(), clock, request.deadline(), reference == null,
                    controlMaterial(request, null, target, reference))) {
                return action.apply(gateway);
            }
        }
        OfficialGatewayFactory factory = officialGatewayFactory == null ? OfficialGateway::new : officialGatewayFactory;
        if (binding.authMode() == OpenSandboxControlAuthMode.NONE) {
            connectionConfig(binding, Optional.empty(), environmentLookup);
            try (Gateway gateway = factory.open(binding, Optional.empty())) {
                return action.apply(gateway);
            }
        }
        SandboxProviderCredentialPort requiredCredentialPort = credentialPort.orElseThrow(() ->
                new IllegalStateException("OpenSandbox API_KEY mode requires a Provider credential port"));
        return requiredCredentialPort.use(
                access.scope(),
                "opensandbox",
                new SandboxProviderCredentialReference(binding.credentialReference()),
                "opensandbox-control",
                secret -> {
                    String apiKey = new String(secret, StandardCharsets.UTF_8);
                    try (Gateway gateway = factory.open(binding, Optional.of(apiKey))) {
                        return action.apply(gateway);
                    }
                });
    }

    void probe(SandboxProviderCredentialPort.Candidate candidate,
            OpenSandboxProviderBindingCodec.OpenSandboxRoute route) {
        var target = OpenSandboxProviderBindingCodec.controlTarget(route.apiBaseUri(), route.runtimeProfile(),
                route.runtimeImageDigest(), route.runtimePort(), route.namespace());
        var reference = route.authMode() == OpenSandboxControlAuthMode.API_KEY
                ? new SandboxProviderCredentialReference(route.credentialReference()) : null;
        try (var gateway = new OpenSandboxPinnedControlPlane(target.endpoint(), clock, candidate.deadline(), reference == null,
                controlMaterial(null, candidate, target, reference))) {
            gateway.list(Map.of("saasforge.probe", "connection"));
        }
    }

    private OpenSandboxPinnedControlPlane.Authorization controlMaterial(SandboxProviderRequestContext request,
            SandboxProviderCredentialPort.Candidate candidate, SandboxProviderCredentialPort.Target target,
            SandboxProviderCredentialReference reference) {
        return (wire, action) -> {
            if (reference == null) {
                String fallback = environmentLookup.apply("OPEN_SANDBOX_API_KEY");
                if (fallback != null && !fallback.isBlank()) {
                    throw new IllegalStateException("OPEN_SANDBOX_API_KEY must be unset when OpenSandbox authMode is NONE");
                }
                credentialPort.ifPresent(port -> {
                    if (candidate == null) port.authorizeAnonymousControl(request, "opensandbox", target, wire);
                    else port.authorizeAnonymousProbe(candidate, "opensandbox", target, wire);
                });
                return action.apply(null);
            }
            var port = credentialPort.orElseThrow(() ->
                    new IllegalStateException("OpenSandbox API_KEY mode requires a Provider credential port"));
            Function<byte[], okhttp3.Response> send = bytes -> action.apply(new String(bytes, StandardCharsets.UTF_8));
            return candidate == null
                    ? port.useControl(request, "opensandbox", reference, "opensandbox-control", target, wire, request.deadline(), send)
                    : port.probeControl(candidate, "opensandbox", reference, "opensandbox-control", target, wire, send);
        };
    }

    private static boolean localDocker(OpenSandboxBinding binding) {
        String host = binding.apiBaseUri().getHost();
        return "local-docker".equals(binding.runtimeProfile()) && ("localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host) || "::1".equals(host) || "[::1]".equals(host));
    }

    private static boolean exactMatch(
            RemoteSandbox candidate,
            OpenSandboxBinding binding,
            Map<String, String> expectedMetadata
    ) {
        return expectedMetadata.entrySet().stream()
                .allMatch(entry -> entry.getValue().equals(candidate.metadata().get(entry.getKey())))
                && reportedImageMatches(candidate.imageDigest(), binding.runtimeImageDigest());
    }

    private static boolean reportedImageMatches(String reportedImage, String expectedDigest) {
        int digestOffset = reportedImage.lastIndexOf("@sha256:");
        String reportedDigest = digestOffset >= 0 ? reportedImage.substring(digestOffset + 1) : reportedImage;
        // Docker-backed servers may return a display tag for an image originally selected by digest.
        // The exact authenticated metadata above binds the pinned runtime; an explicit digest must still agree.
        return !reportedDigest.startsWith("sha256:") || expectedDigest.equals(reportedDigest);
    }

    @FunctionalInterface
    interface GatewayFactory {
        Gateway open(SandboxRuntimeScope scope, OpenSandboxBinding binding, String purpose);
    }

    @FunctionalInterface
    interface OfficialGatewayFactory {
        Gateway open(OpenSandboxBinding binding, Optional<String> apiKey);
    }

    interface Gateway extends AutoCloseable {
        RemoteSandbox create(OpenSandboxBinding binding, CreateSpec spec);

        List<RemoteSandbox> list(Map<String, String> metadata);

        default RemoteSandbox inspect(String sandboxId) {
            throw new UnsupportedOperationException();
        }

        default RemoteSandbox renew(String sandboxId, Duration ttl) {
            throw new UnsupportedOperationException();
        }

        default void pause(String sandboxId) {
            throw new UnsupportedOperationException();
        }

        default void resume(String sandboxId) {
            throw new UnsupportedOperationException();
        }

        default void kill(String sandboxId) {
            throw new UnsupportedOperationException();
        }

        default RemoteSnapshot createSnapshot(String sandboxId, String name) {
            throw new UnsupportedOperationException();
        }

        default RemoteEndpoint signedEndpoint(String sandboxId, int port, Duration ttl) {
            throw new UnsupportedOperationException();
        }

        default RemoteMetrics metrics(String sandboxId) {
            throw new UnsupportedOperationException();
        }

        @Override
        default void close() {
        }
    }

    public record CreateSpec(Map<String, String> metadata, Duration logicalTtl, String runtimeBearerToken) {
        public CreateSpec {
            metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata must not be null"));
            physicalTtl(logicalTtl);
            if (runtimeBearerToken == null || runtimeBearerToken.length() < 16) {
                throw new IllegalArgumentException("runtimeBearerToken must contain at least 16 characters");
            }
        }
    }

    public record RemoteSandbox(
            String id,
            String state,
            Instant expiresAt,
            String imageDigest,
            Map<String, String> metadata
    ) {
        public RemoteSandbox {
            id = requireText(id, "id");
            state = requireText(state, "state");
            Objects.requireNonNull(expiresAt, "expiresAt must not be null");
            imageDigest = requireText(imageDigest, "imageDigest");
            metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata must not be null"));
        }
    }

    public record RemoteEndpoint(URI endpoint, Map<String, String> headers) {
        public RemoteEndpoint {
            Objects.requireNonNull(endpoint, "endpoint must not be null");
            headers = Map.copyOf(Objects.requireNonNull(headers, "headers must not be null"));
        }
    }

    public record RemoteSnapshot(String id, String state, Instant createdAt) {
    }

    public record RemoteMetrics(double cpuUsedPercent, long memoryUsedBytes, long memoryTotalBytes, Instant observedAt) {
    }

    public static final class OpenSandboxAcceptanceUnknownException extends RuntimeException {
        public OpenSandboxAcceptanceUnknownException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final class OfficialGateway implements Gateway {
        private final OpenSandboxBinding binding;
        private final ConnectionConfig connectionConfig;
        private final SandboxManager manager;
        private final HttpClient readinessClient;

        private OfficialGateway(OpenSandboxBinding binding, Optional<String> apiKey) {
            this.binding = binding;
            this.connectionConfig = connectionConfig(binding, apiKey, System::getenv);
            this.manager = SandboxManager.builder().connectionConfig(connectionConfig).build();
            this.readinessClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(2))
                    .build();
        }

        @Override
        public RemoteSandbox create(OpenSandboxBinding binding, CreateSpec spec) {
            try (Sandbox sandbox = Sandbox.builder()
                    .image(binding.runtimeImageDigest())
                    .entrypoint("/opt/saasforge-runtime/bin/saasforge-sandbox-runtime")
                    .env("SANDBOX_RUNTIME_TOKEN", spec.runtimeBearerToken())
                    .env("SANDBOX_RUNTIME_DIR", "/var/lib/saasforge-sandbox-runtime")
                    .env("SANDBOX_WORKSPACE_BINDING", binding.bindingDigest())
                    .env(
                            "SANDBOX_PHYSICAL_SESSION_BINDING",
                            SandboxContentDigests.sha256(spec.runtimeBearerToken().getBytes(StandardCharsets.UTF_8)))
                    .metadata(spec.metadata())
                    .timeout(physicalTtl(spec.logicalTtl()))
                    .readyTimeout(Duration.ofSeconds(30))
                    .healthCheckPollingInterval(Duration.ofMillis(200))
                    .healthCheck(this::runtimeReady)
                    .connectionConfig(connectionConfig)
                    .build()) {
                return remote(sandbox.getInfo());
            }
        }

        @Override
        public List<RemoteSandbox> list(Map<String, String> metadata) {
            SandboxFilter filter = SandboxFilter.builder().metadata(metadata).pageSize(100).page(1).build();
            return manager.listSandboxInfos(filter).getSandboxInfos().stream().map(OfficialGateway::remote).toList();
        }

        @Override
        public RemoteSandbox inspect(String sandboxId) {
            return remote(manager.getSandboxInfo(sandboxId));
        }

        @Override
        public RemoteSandbox renew(String sandboxId, Duration ttl) {
            manager.renewSandbox(sandboxId, ttl);
            return inspect(sandboxId);
        }

        @Override
        public void pause(String sandboxId) {
            manager.pauseSandbox(sandboxId);
        }

        @Override
        public void resume(String sandboxId) {
            try (Sandbox ignored = Sandbox.resumer()
                    .sandboxId(sandboxId)
                    .connectionConfig(connectionConfig)
                    .resumeTimeout(Duration.ofSeconds(30))
                    .healthCheckPollingInterval(Duration.ofMillis(200))
                    .healthCheck(this::runtimeReady)
                    .resume()) {
                // The official SDK owns readiness polling and endpoint re-resolution.
            }
        }

        @Override
        public void kill(String sandboxId) {
            manager.killSandbox(sandboxId);
        }

        @Override
        public RemoteSnapshot createSnapshot(String sandboxId, String name) {
            SnapshotInfo created = manager.createSnapshot(sandboxId, name);
            SnapshotInfo snapshot = manager.waitForSnapshotReady(
                    created.getId(), Duration.ofSeconds(30), Duration.ofMillis(200));
            return new RemoteSnapshot(snapshot.getId(), snapshot.getStatus().getState(), snapshot.getCreatedAt().toInstant());
        }

        @Override
        public RemoteEndpoint signedEndpoint(String sandboxId, int port, Duration ttl) {
            try (Sandbox sandbox = Sandbox.connector()
                    .sandboxId(sandboxId)
                    .execdPort(port)
                    .skipHealthCheck(true)
                    .connectionConfig(connectionConfig)
                    .connect()) {
                SandboxEndpoint endpoint = localDockerBinding()
                        ? sandbox.getEndpoint(port)
                        : sandbox.getSignedEndpoint(port, signedEndpointExpiresAt(ttl, Instant.now()));
                return new RemoteEndpoint(
                        endpointUri(endpoint.getEndpoint(), binding.apiBaseUri().getScheme()),
                        endpoint.getHeaders());
            }
        }

        private boolean localDockerBinding() {
            String host = binding.apiBaseUri().getHost();
            return "local-docker".equals(binding.runtimeProfile())
                    && ("localhost".equalsIgnoreCase(host)
                    || "127.0.0.1".equals(host)
                    || "::1".equals(host));
        }

        private boolean runtimeReady(Sandbox sandbox) {
            try {
                SandboxEndpoint endpoint = sandbox.getEndpoint(binding.runtimePort());
                URI base = endpointUri(endpoint.getEndpoint(), binding.apiBaseUri().getScheme());
                URI probe = base.resolve("/");
                HttpRequest request = HttpRequest.newBuilder(probe)
                        .timeout(Duration.ofSeconds(2))
                        .GET()
                        .build();
                readinessClient.send(request, HttpResponse.BodyHandlers.discarding());
                return true;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return false;
            } catch (RuntimeException | java.io.IOException exception) {
                return false;
            }
        }

        @Override
        public RemoteMetrics metrics(String sandboxId) {
            try (Sandbox sandbox = Sandbox.connector()
                    .sandboxId(sandboxId)
                    .skipHealthCheck(true)
                    .connectionConfig(connectionConfig)
                    .connect()) {
                SandboxMetrics metrics = sandbox.getMetrics();
                return new RemoteMetrics(
                        metrics.getCpuUsedPercentage(),
                        Math.round(metrics.getMemoryUsedInMiB() * 1024D * 1024D),
                        Math.round(metrics.getMemoryTotalInMiB() * 1024D * 1024D),
                        Instant.ofEpochSecond(metrics.getTimestamp()));
            }
        }

        @Override
        public void close() {
            manager.close();
        }

        private static RemoteSandbox remote(SandboxInfo info) {
            String state = info.getStatus() == null ? "Unknown" : info.getStatus().getState();
            Instant expiresAt = info.getExpiresAt() == null ? Instant.MAX : info.getExpiresAt().toInstant();
            String image = info.getImage() == null ? "unknown" : info.getImage().getImage();
            return new RemoteSandbox(info.getId(), state, expiresAt, image, info.getMetadata());
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
