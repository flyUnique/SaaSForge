package io.saasforge.sandbox.opensandbox;

import com.alibaba.opensandbox.sandbox.api.SandboxesApi;
import com.alibaba.opensandbox.sandbox.api.SnapshotsApi;
import com.alibaba.opensandbox.sandbox.api.models.CreateSandboxRequest;
import com.alibaba.opensandbox.sandbox.api.models.CreateSnapshotRequest;
import com.alibaba.opensandbox.sandbox.api.models.ImageSpec;
import com.alibaba.opensandbox.sandbox.api.models.RenewSandboxExpirationRequest;
import com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxReadyTimeoutException;
import com.alibaba.opensandbox.sandbox.domain.exceptions.SnapshotFailedException;
import com.alibaba.opensandbox.sandbox.infrastructure.adapters.converter.ExceptionConverterKt;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort.WireRequest;
import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Response;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import static io.saasforge.sandbox.opensandbox.OpenSandboxSdkAdapter.endpointUri;
import static io.saasforge.sandbox.opensandbox.OpenSandboxSdkAdapter.physicalTtl;

/** Official generated SDK with a pinned, single-attempt transport for lifecycle requests. */
final class OpenSandboxPinnedControlPlane implements OpenSandboxSdkAdapter.Gateway {
    private final SandboxesApi sandboxes;
    private final SnapshotsApi snapshots;
    private final OkHttpClient client;
    private final Clock clock;
    private final Instant deadline;
    private final HttpClient readiness = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    OpenSandboxPinnedControlPlane(URI endpoint, Clock clock, Instant deadline, boolean loopbackOnly,
            Authorization authorization) {
        this(endpoint, clock, deadline, loopbackOnly, Dns.SYSTEM, ProxySelector.getDefault(), authorization);
    }

    OpenSandboxPinnedControlPlane(URI endpoint, Clock clock, Instant deadline, boolean loopbackOnly, Dns dns,
            ProxySelector proxySelector, Authorization authorization) {
        this.clock = clock;
        this.deadline = deadline;
        var base = HttpUrl.get(endpoint);
        var builder = new OkHttpClient.Builder()
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(Duration.ofMillis(remainingMillis()))
                .addInterceptor(chain -> {
                    var request = chain.request();
                    var destination = request.url();
                    if (!base.scheme().equals(destination.scheme()) || !base.host().equals(destination.host())
                            || base.port() != destination.port()
                            || !destination.encodedPath().startsWith(base.encodedPath() + "/")) {
                        throw new SandboxProtocolException("OpenSandbox control request escaped its pinned endpoint");
                    }
                    try {
                        return authorization.use(new WireRequest(request.method(), destination.uri()), key -> {
                            int remaining = Math.toIntExact(remainingMillis());
                            var headers = request.newBuilder().tag(PhysicalAttempt.class, new PhysicalAttempt());
                            if (key != null) headers.header("OPEN-SANDBOX-API-KEY", key);
                            try {
                                return chain.withConnectTimeout(remaining, java.util.concurrent.TimeUnit.MILLISECONDS)
                                        .withReadTimeout(remaining, java.util.concurrent.TimeUnit.MILLISECONDS)
                                        .withWriteTimeout(remaining, java.util.concurrent.TimeUnit.MILLISECONDS).proceed(headers.build());
                            } catch (IOException exception) {
                                throw new UncheckedIOException(exception);
                            }
                        });
                    } catch (UncheckedIOException exception) {
                        throw exception.getCause();
                    }
                })
                .addNetworkInterceptor(chain -> {
                    var attempt = chain.request().tag(PhysicalAttempt.class);
                    if (attempt == null || !attempt.started().compareAndSet(false, true)) {
                        throw new IOException("OpenSandbox control transport rejected an automatic retry");
                    }
                    remainingMillis();
                    return chain.proceed(chain.request());
                });
        if (proxySelector != null) {
            builder.proxySelector(proxySelector);
        }
        if (loopbackOnly || "http".equals(base.scheme())) {
            if (!OpenSandboxProviderBindingCodec.isLoopback(base.host())) {
                throw new IllegalArgumentException("OpenSandbox control endpoint must use a loopback host");
            }
            builder.proxy(Proxy.NO_PROXY).dns(host -> {
                var addresses = dns.lookup(host);
                if (addresses.isEmpty() || !addresses.stream().allMatch(java.net.InetAddress::isLoopbackAddress)) {
                    throw new java.net.UnknownHostException("OpenSandbox control endpoint must resolve to loopback");
                }
                return addresses;
            });
        }
        this.client = builder.build();
        this.sandboxes = new SandboxesApi(endpoint.toASCIIString(), client);
        this.snapshots = new SnapshotsApi(endpoint.toASCIIString(), client);
    }

    @Override
    public OpenSandboxSdkAdapter.RemoteSandbox create(OpenSandboxProviderBindingCodec.OpenSandboxBinding binding,
            OpenSandboxSdkAdapter.CreateSpec spec) {
        var command = new CreateSandboxRequest(new ImageSpec(binding.runtimeImageDigest(), null),
                null, null, Math.toIntExact(physicalTtl(spec.logicalTtl()).toSeconds()),
                Map.of("cpu", "1", "memory", "2Gi"), null,
                Map.of("SANDBOX_RUNTIME_TOKEN", spec.runtimeBearerToken(),
                        "SANDBOX_RUNTIME_DIR", "/var/lib/saasforge-sandbox-runtime",
                        "SANDBOX_WORKSPACE_BINDING", binding.bindingDigest(),
                        "SANDBOX_PHYSICAL_SESSION_BINDING", SandboxContentDigests.sha256(
                                spec.runtimeBearerToken().getBytes(StandardCharsets.UTF_8))),
                spec.metadata(), null, List.of("/opt/saasforge-runtime/bin/saasforge-sandbox-runtime"),
                null, null, false, null, Map.of());
        var created = call(() -> sandboxes.sandboxesPost(command));
        waitReady(binding, created.getId());
        return inspect(created.getId());
    }

    @Override
    public List<OpenSandboxSdkAdapter.RemoteSandbox> list(Map<String, String> metadata) {
        String query = metadata.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(entry -> entry.getKey() + "=" + entry.getValue()).collect(Collectors.joining("&"));
        return call(() -> sandboxes.sandboxesGet(null, query, 1, 100)).getItems().stream()
                .map(OpenSandboxPinnedControlPlane::remote).toList();
    }

    @Override
    public OpenSandboxSdkAdapter.RemoteSandbox inspect(String sandboxId) {
        return remote(call(() -> sandboxes.sandboxesSandboxIdGet(sandboxId)));
    }

    @Override
    public OpenSandboxSdkAdapter.RemoteSandbox renew(String sandboxId, Duration ttl) {
        call(() -> sandboxes.sandboxesSandboxIdRenewExpirationPost(sandboxId,
                new RenewSandboxExpirationRequest(OffsetDateTime.ofInstant(clock.instant().plus(ttl), ZoneOffset.UTC))));
        return inspect(sandboxId);
    }

    @Override
    public void pause(String sandboxId) {
        call(() -> { sandboxes.sandboxesSandboxIdPausePost(sandboxId); return null; });
    }

    @Override
    public void resume(String sandboxId) {
        call(() -> { sandboxes.sandboxesSandboxIdResumePost(sandboxId); return null; });
    }

    void resumeAndWait(OpenSandboxProviderBindingCodec.OpenSandboxBinding binding, String sandboxId) {
        resume(sandboxId);
        waitReady(binding, sandboxId);
    }

    @Override
    public void kill(String sandboxId) {
        call(() -> { sandboxes.sandboxesSandboxIdDelete(sandboxId); return null; });
    }

    @Override
    public OpenSandboxSdkAdapter.RemoteSnapshot createSnapshot(String sandboxId, String name) {
        var created = call(() -> snapshots.sandboxesSandboxIdSnapshotsPost(sandboxId, new CreateSnapshotRequest(name)));
        var snapshot = created;
        while (true) {
            if (!created.getId().equals(snapshot.getId()) || !sandboxId.equals(snapshot.getSandboxId())) {
                throw new SandboxProtocolException("OpenSandbox snapshot did not match the requested identity");
            }
            switch (snapshot.getStatus().getState().toUpperCase(java.util.Locale.ROOT)) {
                case "READY" -> {
                    if (!clock.instant().isBefore(deadline)) {
                        throw new SandboxReadyTimeoutException("OpenSandbox snapshot readiness deadline expired", null);
                    }
                    return new OpenSandboxSdkAdapter.RemoteSnapshot(snapshot.getId(), snapshot.getStatus().getState(),
                            snapshot.getCreatedAt().toInstant());
                }
                case "FAILED" -> throw new SnapshotFailedException("OpenSandbox snapshot failed", null);
                default -> {
                    pauseUntilNextPoll();
                    snapshot = call(() -> snapshots.snapshotsSnapshotIdGet(created.getId()));
                }
            }
        }
    }

    @Override
    public OpenSandboxSdkAdapter.RemoteEndpoint signedEndpoint(String sandboxId, int port, Duration ttl) {
        return endpoint(sandboxId, port, Long.toString(OpenSandboxSdkAdapter.signedEndpointExpiresAt(ttl, clock.instant())));
    }

    OpenSandboxSdkAdapter.RemoteEndpoint endpoint(String sandboxId, int port, String expiry) {
        var value = call(() -> sandboxes.sandboxesSandboxIdEndpointsPortGet(sandboxId, port, false, expiry));
        return new OpenSandboxSdkAdapter.RemoteEndpoint(endpointUri(value.getEndpoint(), clientScheme()),
                value.getHeaders() == null ? Map.of() : value.getHeaders());
    }

    private String clientScheme() {
        return URI.create(sandboxes.getBaseUrl()).getScheme();
    }

    private void waitReady(OpenSandboxProviderBindingCodec.OpenSandboxBinding binding, String sandboxId) {
        while (true) {
            try {
                var endpoint = endpoint(sandboxId, binding.runtimePort(), null);
                var probe = HttpRequest.newBuilder(endpoint.endpoint().resolve("/"))
                        .timeout(Duration.ofMillis(Math.min(remainingMillis(), 2000))).GET().build();
                readiness.send(probe, HttpResponse.BodyHandlers.discarding());
                return;
            } catch (com.alibaba.opensandbox.sandbox.domain.exceptions.SandboxApiException | IOException unavailable) {
                pauseUntilNextPoll();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new SandboxProtocolException("OpenSandbox runtime readiness interrupted");
            }
        }
    }

    private long remainingMillis() {
        long millis = Duration.between(clock.instant(), deadline).toMillis();
        if (millis <= 0) throw new SandboxProtocolException("OpenSandbox control deadline expired");
        return millis;
    }

    private void pauseUntilNextPoll() {
        try {
            Thread.sleep(Math.min(remainingMillis(), 200));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new SandboxProtocolException("OpenSandbox polling interrupted");
        }
    }

    private static OpenSandboxSdkAdapter.RemoteSandbox remote(com.alibaba.opensandbox.sandbox.api.models.Sandbox info) {
        return new OpenSandboxSdkAdapter.RemoteSandbox(info.getId(), info.getStatus().getState(),
                info.getExpiresAt() == null ? Instant.MAX : info.getExpiresAt().toInstant(),
                info.getImage() == null ? "unknown" : info.getImage().getUri(),
                info.getMetadata() == null ? Map.of() : info.getMetadata());
    }

    @Override
    public void close() {
        client.connectionPool().evictAll();
    }

    private static <T> T call(SdkCall<T> operation) {
        try {
            return operation.send();
        } catch (IOException | com.alibaba.opensandbox.sandbox.api.infrastructure.ClientException
                | com.alibaba.opensandbox.sandbox.api.infrastructure.ServerException exception) {
            throw ExceptionConverterKt.toSandboxException(exception);
        }
    }

    private record PhysicalAttempt(AtomicBoolean started) {
        PhysicalAttempt() { this(new AtomicBoolean()); }
    }

    @FunctionalInterface
    private interface SdkCall<T> {
        T send() throws IOException;
    }

    @FunctionalInterface
    interface Authorization {
        Response use(WireRequest wire, Function<String, Response> action);
    }
}
