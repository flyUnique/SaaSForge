package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.e2b.E2bControlModels.E2bBoundedSelector;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bControlMetrics;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bControlSession;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bCreateCommand;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bRestoreCommand;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bSnapshot;
import io.saasforge.sandbox.e2b.E2bControlModels.State;
import io.saasforge.sandbox.e2b.generated.control.ApiClient;
import io.saasforge.sandbox.e2b.generated.control.ApiException;
import io.saasforge.sandbox.e2b.generated.control.api.SandboxesApi;
import io.saasforge.sandbox.e2b.generated.control.api.SnapshotsApi;
import io.saasforge.sandbox.e2b.generated.control.model.ConnectSandbox;
import io.saasforge.sandbox.e2b.generated.control.model.ListedSandbox;
import io.saasforge.sandbox.e2b.generated.control.model.NewSandbox;
import io.saasforge.sandbox.e2b.generated.control.model.ResumedSandbox;
import io.saasforge.sandbox.e2b.generated.control.model.Sandbox;
import io.saasforge.sandbox.e2b.generated.control.model.SandboxDetail;
import io.saasforge.sandbox.e2b.generated.control.model.SandboxMetric;
import io.saasforge.sandbox.e2b.generated.control.model.SandboxNetworkConfig;
import io.saasforge.sandbox.e2b.generated.control.model.SandboxPauseRequest;
import io.saasforge.sandbox.e2b.generated.control.model.SandboxSnapshotRequest;
import io.saasforge.sandbox.e2b.generated.control.model.SandboxTimeoutRequest;
import io.saasforge.sandbox.e2b.generated.control.model.SnapshotInfo;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort.WireRequest;
import org.apache.hc.client5.http.classic.ExecChain;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.ChainElement;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.ClassicHttpRequest;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.util.Timeout;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class GeneratedE2bControlPlaneClient implements E2bControlPlaneClient {

    private static final Duration MAX_PHYSICAL_TTL = Duration.ofHours(24);
    private static final ScheduledThreadPoolExecutor DEADLINES = new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().daemon().name("e2b-control-deadline").factory());

    static {
        DEADLINES.setRemoveOnCancelPolicy(true);
    }

    private final URI controlBaseUri;
    private final Authorization authorization;
    private final Duration requestTimeout;
    private final int maxResponseBytes;
    private final Clock clock;

    public GeneratedE2bControlPlaneClient(
            URI controlBaseUri,
            String apiKey,
            Duration requestTimeout,
            int maxResponseBytes,
            Clock clock
    ) {
        this(controlBaseUri, new Authorization() {
            @Override
            public <T> T use(Instant deadline, WireRequest wire, java.util.function.Function<String, T> call) {
                return call.apply(text(apiKey, "apiKey"));
            }
        }, requestTimeout, maxResponseBytes, clock);
    }

    GeneratedE2bControlPlaneClient(URI controlBaseUri, Authorization authorization,
            Duration requestTimeout, int maxResponseBytes, Clock clock) {
        this.controlBaseUri = controlUri(controlBaseUri);
        this.authorization = Objects.requireNonNull(authorization);
        this.requestTimeout = positive(requestTimeout, "requestTimeout");
        if (maxResponseBytes <= 0) {
            throw new IllegalArgumentException("maxResponseBytes must be positive");
        }
        this.maxResponseBytes = maxResponseBytes;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public E2bControlSession create(E2bCreateCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        NewSandbox request = new NewSandbox()
                .templateID(command.templateId())
                .timeout(ttlSeconds(command.ttl()))
                .autoPause(false)
                .secure(true)
                .allowInternetAccess(command.networkAllowed())
                .network(new SandboxNetworkConfig().allowPublicTraffic(false))
                .metadata(command.metadata());
        return invoke(command.deadline(), true, api -> created(
                api.sandboxesPost(request, Map.of())));
    }

    @Override
    public E2bControlSession inspect(String sandboxId, Instant deadline) {
        return invoke(deadline, false, api -> detailed(
                api.sandboxesSandboxIDGet(text(sandboxId, "sandboxId"), Map.of())));
    }

    @Override
    public E2bControlSession connect(String sandboxId, Instant deadline) {
        return invoke(deadline, true, api -> created(api.sandboxesSandboxIDConnectPost(
                text(sandboxId, "sandboxId"),
                new ConnectSandbox().timeout(ttlSeconds(MAX_PHYSICAL_TTL)),
                Map.of())));
    }

    @Override
    public List<E2bControlSession> list(E2bBoundedSelector selector, Instant deadline) {
        Objects.requireNonNull(selector, "selector must not be null");
        return invoke(deadline, false, api -> api.v2SandboxesGet(
                        metadataQuery(selector.metadata()), null, null, null, null, null, selector.limit(), Map.of()))
                .stream()
                .map(GeneratedE2bControlPlaneClient::listed)
                .toList();
    }

    @Override
    public E2bControlSession renew(String sandboxId, Instant expiresAt, Instant deadline) {
        String id = text(sandboxId, "sandboxId");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        Duration requested = Duration.between(clock.instant(), expiresAt);
        invoke(deadline, true, api -> {
            api.sandboxesSandboxIDTimeoutPost(
                    id, new SandboxTimeoutRequest().timeout(ttlSeconds(requested)), Map.of());
            return null;
        });
        return inspect(id, deadline);
    }

    @Override
    public E2bControlSession pause(String sandboxId, Instant deadline) {
        String id = text(sandboxId, "sandboxId");
        invoke(deadline, true, api -> {
            api.sandboxesSandboxIDPausePost(id, new SandboxPauseRequest().memory(false), Map.of());
            return null;
        });
        return stateOnly(id, State.PAUSED);
    }

    @Override
    public E2bControlSession resume(String sandboxId, Instant deadline) {
        String id = text(sandboxId, "sandboxId");
        return invoke(deadline, true, api -> created(api.sandboxesSandboxIDResumePost(
                id, new ResumedSandbox().timeout(ttlSeconds(MAX_PHYSICAL_TTL)), Map.of())));
    }

    @Override
    public void kill(String sandboxId, Instant deadline) {
        invoke(deadline, true, api -> {
            api.sandboxesSandboxIDDelete(text(sandboxId, "sandboxId"), Map.of());
            return null;
        });
    }

    @Override
    public E2bControlMetrics metrics(String sandboxId, Instant deadline) {
        List<SandboxMetric> metrics = invoke(deadline, false, api -> api.sandboxesSandboxIDMetricsGet(
                text(sandboxId, "sandboxId"), null, null, Map.of()));
        if (metrics.isEmpty()) {
            return new E2bControlMetrics(Map.of(), Map.of("available", "false"));
        }
        SandboxMetric latest = metrics.getLast();
        Map<String, Long> counters = new LinkedHashMap<>();
        put(counters, "memoryUsedBytes", latest.getMemUsed());
        put(counters, "memoryTotalBytes", latest.getMemTotal());
        put(counters, "diskUsedBytes", latest.getDiskUsed());
        put(counters, "diskTotalBytes", latest.getDiskTotal());
        Map<String, String> dimensions = new LinkedHashMap<>();
        dimensions.put("available", "true");
        if (latest.getCpuCount() != null) {
            dimensions.put("cpuCount", latest.getCpuCount().toString());
        }
        if (latest.getCpuUsedPct() != null) {
            dimensions.put("cpuUsedPercent", latest.getCpuUsedPct().toString());
        }
        return new E2bControlMetrics(counters, dimensions);
    }

    @Override
    public E2bSnapshot createSnapshot(String sandboxId, String name, Instant deadline) {
        SnapshotInfo snapshot = invoke(deadline, true, api -> api.sandboxesSandboxIDSnapshotsPost(
                text(sandboxId, "sandboxId"),
                new SandboxSnapshotRequest().name(text(name, "name")),
                Map.of()));
        return snapshot(snapshot);
    }

    @Override
    public List<E2bSnapshot> findSnapshots(String sandboxId, String name, Instant deadline) {
        return invokeSdk(deadline, false, client -> new SnapshotsApi(client)
                .snapshotsGet(text(sandboxId, "sandboxId"), text(name, "name"), 2, null, Map.of()))
                .stream().map(GeneratedE2bControlPlaneClient::snapshot).toList();
    }

    private static E2bSnapshot snapshot(SnapshotInfo snapshot) {
        Optional<String> qualifiedName = snapshot.getNames() == null || snapshot.getNames().isEmpty()
                ? Optional.empty()
                : Optional.of(snapshot.getNames().getFirst());
        return new E2bSnapshot(snapshot.getSnapshotID(), qualifiedName);
    }

    @Override
    public E2bControlSession restoreSnapshot(E2bRestoreCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        NewSandbox request = new NewSandbox()
                .templateID(command.snapshotTemplateId())
                .timeout(ttlSeconds(command.ttl()))
                .autoPause(false)
                .secure(true)
                .allowInternetAccess(command.networkAllowed())
                .network(new SandboxNetworkConfig().allowPublicTraffic(false))
                .metadata(command.metadata());
        return invoke(command.deadline(), true, api -> created(api.sandboxesPost(request, Map.of())));
    }

    private <T> T invoke(Instant deadline, boolean mutating, Call<T> call) {
        return invokeSdk(deadline, mutating, client -> call.invoke(new SandboxesApi(client)));
    }

    private <T> T invokeSdk(Instant deadline, boolean mutating, SdkCall<T> call) {
        try (var transport = transport(deadline, mutating)) {
            var client = new ApiClient(transport).setBasePath(controlBaseUri.toString());
            return call.invoke(client);
        } catch (ApiException exception) {
            int code = exception.getCode();
            throw new E2bControlPlaneException(code, mutating && (code == 0 || code >= 500));
        } catch (E2bControlPlaneException exception) {
            throw exception;
        } catch (RuntimeException | IOException exception) {
            throw new E2bControlPlaneException(0, mutating);
        }
    }

    private CloseableHttpClient transport(Instant deadline, boolean mutating) {
        Instant startedAt = clock.instant();
        Duration remaining = Duration.between(startedAt, Objects.requireNonNull(deadline, "deadline must not be null"));
        if (remaining.isZero() || remaining.isNegative()) {
            throw new E2bControlPlaneException(0, false);
        }
        Duration budget = remaining.compareTo(requestTimeout) < 0 ? remaining : requestTimeout;
        Timeout timeout = Timeout.of(budget);
        Instant wireDeadline = startedAt.plus(budget);
        return HttpClients.custom()
                .disableAutomaticRetries()
                .disableRedirectHandling()
                .disableCookieManagement()
                .disableAuthCaching()
                .disableContentCompression()
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setAuthenticationEnabled(false)
                        .setConnectTimeout(timeout)
                        .setConnectionRequestTimeout(timeout)
                        .setResponseTimeout(timeout)
                        .build())
                .addExecInterceptorBefore(ChainElement.MAIN_TRANSPORT.name(), "authorized-e2b-control",
                        (request, scope, chain) -> sendOnce(request, scope, chain, deadline, wireDeadline, mutating))
                .build();
    }

    private ClassicHttpResponse sendOnce(ClassicHttpRequest request, ExecChain.Scope scope, ExecChain chain,
            Instant deadline, Instant wireDeadline, boolean mutating) throws IOException {
        URI target;
        try {
            target = scope.originalRequest.getUri();
        } catch (URISyntaxException invalid) {
            throw new E2bControlPlaneException(0, false);
        }
        var wire = new WireRequest(request.getMethod(), target);
        try {
            return authorization.use(deadline, wire, key -> {
                Duration budget = Duration.between(clock.instant(), wireDeadline);
                if (budget.isZero() || budget.isNegative()) {
                    throw new E2bControlPlaneException(0, false);
                }
                var cancellation = DEADLINES.schedule(scope.execRuntime::discardEndpoint,
                        budget.toNanos(), TimeUnit.NANOSECONDS);
                request.setHeader("X-API-Key", key);
                try {
                    return boundedResponse(chain.proceed(request, scope), scope, mutating);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                } catch (HttpException failure) {
                    throw new E2bControlPlaneException(0, mutating);
                } finally {
                    request.removeHeaders("X-API-Key");
                    cancellation.cancel(false);
                }
            });
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    private ClassicHttpResponse boundedResponse(ClassicHttpResponse response, ExecChain.Scope scope, boolean mutating)
            throws IOException {
        var entity = response.getEntity();
        if (entity == null) return response;
        boolean buffered = false;
        try {
            if (entity.getContentLength() > maxResponseBytes) {
                throw oversizedResponse(response.getCode(), mutating);
            }
            var input = entity.getContent();
            byte[] bytes = input.readNBytes(maxResponseBytes);
            if (input.read() != -1) {
                throw oversizedResponse(response.getCode(), mutating);
            }
            var contentType = ContentType.parse(entity.getContentType());
            response.setEntity(new ByteArrayEntity(bytes, contentType));
            buffered = true;
            return response;
        } finally {
            if (!buffered) {
                scope.execRuntime.discardEndpoint();
                response.close();
            }
        }
    }

    private static E2bControlPlaneException oversizedResponse(int status, boolean mutating) {
        return new E2bControlPlaneException(status, mutating && (status >= 200 && status < 300 || status >= 500));
    }

    interface Authorization {
        <T> T use(Instant deadline, WireRequest wire, java.util.function.Function<String, T> call);
    }

    private static E2bControlSession created(Sandbox sandbox) {
        return new E2bControlSession(
                sandbox.getSandboxID(),
                sandbox.getTemplateID(),
                optional(sandbox.getDomain()),
                optional(sandbox.getEnvdAccessToken()),
                optional(sandbox.getTrafficAccessToken()),
                State.RUNNING,
                Optional.empty(),
                Map.of());
    }

    private static E2bControlSession detailed(SandboxDetail sandbox) {
        return new E2bControlSession(
                sandbox.getSandboxID(),
                sandbox.getTemplateID(),
                optional(sandbox.getDomain()),
                optional(sandbox.getEnvdAccessToken()),
                Optional.empty(),
                state(sandbox.getState() == null ? null : sandbox.getState().toString()),
                sandbox.getEndAt() == null ? Optional.empty() : Optional.of(sandbox.getEndAt().toInstant()),
                sandbox.getMetadata() == null ? Map.of() : sandbox.getMetadata());
    }

    private static E2bControlSession listed(ListedSandbox sandbox) {
        return new E2bControlSession(
                sandbox.getSandboxID(),
                sandbox.getTemplateID(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                state(sandbox.getState() == null ? null : sandbox.getState().toString()),
                sandbox.getEndAt() == null ? Optional.empty() : Optional.of(sandbox.getEndAt().toInstant()),
                sandbox.getMetadata() == null ? Map.of() : sandbox.getMetadata());
    }

    private static E2bControlSession stateOnly(String sandboxId, State state) {
        return new E2bControlSession(
                sandboxId, "unknown", Optional.empty(), Optional.empty(), Optional.empty(), state,
                Optional.empty(), Map.of());
    }

    private static State state(String value) {
        if ("running".equalsIgnoreCase(value)) {
            return State.RUNNING;
        }
        if ("paused".equalsIgnoreCase(value)) {
            return State.PAUSED;
        }
        return State.UNKNOWN;
    }

    private static Optional<String> optional(String value) {
        return value == null || value.isBlank() ? Optional.empty() : Optional.of(value);
    }

    private static String metadataQuery(Map<String, String> metadata) {
        return new TreeMap<>(metadata).entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .reduce((left, right) -> left + "&" + right)
                .orElseThrow();
    }

    private static int ttlSeconds(Duration requested) {
        Duration value = positive(requested, "ttl");
        Duration physical = value.compareTo(MAX_PHYSICAL_TTL) > 0 ? MAX_PHYSICAL_TTL : value;
        long seconds = Math.max(1L, physical.toSeconds());
        return Math.toIntExact(seconds);
    }

    private static void put(Map<String, Long> target, String name, Long value) {
        if (value != null) {
            target.put(name, value);
        }
    }

    static URI controlUri(URI value) {
        Objects.requireNonNull(value, "controlBaseUri must not be null");
        if (value.getScheme() == null || value.getHost() == null || value.getUserInfo() != null
                || value.getFragment() != null || value.getQuery() != null
                || !(value.getPath() == null || value.getPath().isEmpty() || "/".equals(value.getPath()))) {
            throw new IllegalArgumentException("controlBaseUri must be an absolute origin");
        }
        boolean loopback = "127.0.0.1".equals(value.getHost()) || "localhost".equalsIgnoreCase(value.getHost());
        boolean official = "https".equalsIgnoreCase(value.getScheme())
                && "api.e2b.app".equalsIgnoreCase(value.getHost());
        if (!official && !(loopback && "http".equalsIgnoreCase(value.getScheme()))) {
            throw new IllegalArgumentException("controlBaseUri must be the official E2B API origin");
        }
        String normalized = value.toString();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return URI.create(normalized);
    }

    private static String text(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static Duration positive(Duration value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    @FunctionalInterface
    private interface SdkCall<T> {
        T invoke(ApiClient client) throws ApiException;
    }

    @FunctionalInterface
    private interface Call<T> {
        T invoke(SandboxesApi api) throws ApiException;
    }
}
