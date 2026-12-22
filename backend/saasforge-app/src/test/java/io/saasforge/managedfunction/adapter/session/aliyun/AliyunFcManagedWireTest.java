package io.saasforge.managedfunction.adapter.session.aliyun;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionSessionSelector;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionState;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneCredentials;
import io.saasforge.managedfunction.port.ManagedFunctionSessionAuthority;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;

import javax.net.SocketFactory;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AliyunFcManagedWireTest {
    private static final String ACCOUNT = "123456789";
    private static final String HOST = ACCOUNT + ".fcv3.cn-hongkong.aliyuncs.com";
    private static final String SESSION = "lpx-ORIGIN";
    private static final String STS = "fixture-token-valid-only-in-test";
    private static final String ID = "fixture-ak-only-in-test";
    private static final String SECRET = "fixture-secret-only-in-test";

    @Test
    void generatedSdkSignsOriginalTargetUsesStsAndDoesNotReplayOnRedirectOrRetryAfter() throws Exception {
        try (var tls = ControlledHttpsIdentity.create(List.of(HOST))) {
            var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            var requests = new AtomicInteger();
            var admitted = new AtomicInteger();
            var status = new AtomicInteger(200);
            var observed = new AtomicReference<List<String>>();
            server.setHttpsConfigurator(new HttpsConfigurator(tls.sslContext()));
            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                observed.set(List.of(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        exchange.getRequestHeaders().getFirst("x-acs-security-token")));
                byte[] body = """
                        {"sessionId":"lpx-ORIGIN","sessionStatus":"Active","containerId":"fixture-container"}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.getResponseHeaders().add("Location", "/redirected");
                exchange.getResponseHeaders().add("Retry-After", "0");
                exchange.getResponseHeaders().add("Connection", "close");
                exchange.sendResponseHeaders(status.get(), body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            });
            server.start();
            try {
                var clock = Clock.systemUTC();
                var client = controlledClient(tls, server.getAddress().getPort());
                var factory = new ResolvedAliyunFcSessionApiFactory(reference -> { throw new AssertionError("legacy key read"); }, clock, client);
                var controller = new AliyunFcSessionController(target -> { throw new AssertionError("latest profile was consulted"); }, factory, clock);
                var target = target();
                var expires = new AtomicReference<>(clock.instant().plusSeconds(20));
                var authority = new ManagedFunctionSessionAuthority() {
                    @Override public ManagedFunctionControlPlaneProfile profile() { return pinnedProfile(); }
                    @Override public String accountId() { return ACCOUNT; }
                    @Override public <T> T use(Action action, ManagedFunctionTargetSnapshot selected, String session,
                            WireAction<T> wire) throws Exception {
                        assertThat(selected).isEqualTo(target);
                        assertThat(session).isEqualTo(SESSION);
                        assertThat(action).isEqualTo(Action.INSPECT);
                        try (var keys = new ManagedFunctionControlPlaneCredentials(ACCOUNT, ID.toCharArray(), SECRET.toCharArray(), STS.toCharArray())) {
                            return wire.apply(keys, expires.get(), admitted::incrementAndGet);
                        }
                    }
                };
                var selector = new ManagedFunctionSessionSelector(target, "original", SESSION, clock.instant().plusSeconds(15),
                        1, 2, authority);
                assertThat(controller.inspect(selector).state()).isEqualTo(ManagedFunctionSessionState.ACTIVE);
                assertThat(requests.get()).isEqualTo(1);
                assertThat(observed.get()).satisfies(wire -> {
                    assertThat(wire.get(0)).isEqualTo("GET");
                    assertThat(wire.get(1)).isEqualTo("/2023-03-30/functions/sandbox/sessions/lpx-ORIGIN?qualifier=stable");
                    assertThat(wire.get(2)).contains("Credential=" + ID).doesNotContain(SECRET);
                    assertThat(wire.get(3)).isEqualTo(STS);
                });

                for (int rejected : List.of(307, 503)) {
                    client.connectionPool().evictAll();
                    int previous = requests.get();
                    status.set(rejected);
                    assertThatThrownBy(() -> controller.inspect(selector)).hasMessageContaining("ALIYUN_FC_SESSION_INSPECT_FAILED");
                    assertThat(requests.get()).as("HTTP %d is sent only once", rejected).isEqualTo(previous + 1);
                }
                expires.set(Instant.EPOCH);
                assertThatThrownBy(() -> controller.inspect(selector)).hasMessageContaining("ALIYUN_FC_SESSION_INSPECT_FAILED");
                assertThat(requests.get()).isEqualTo(3);
                assertThat(admitted.get()).isEqualTo(3);
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    void overlappingSdkCallsUseSeparateTargetsAndRemoveOnlyTheirOwnRegistryEntries() throws Exception {
        try (var tls = ControlledHttpsIdentity.create(List.of(HOST));
             var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            var started = new java.util.concurrent.CountDownLatch(2);
            var released = new java.util.concurrent.CountDownLatch(1);
            var observed = new java.util.concurrent.ConcurrentHashMap<String, String>();
            server.setExecutor(workers);
            server.setHttpsConfigurator(new HttpsConfigurator(tls.sslContext()));
            server.createContext("/", exchange -> {
                observed.put(exchange.getRequestURI().getPath(), exchange.getRequestHeaders().getFirst("Authorization"));
                started.countDown();
                try {
                    if (!released.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                        throw new java.io.IOException("fixture calls did not overlap");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new java.io.IOException(interrupted);
                }
                byte[] body = """
                        {"sessionId":"lpx-ORIGIN","sessionStatus":"Active","containerId":"fixture-container"}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            });
            server.start();
            var prior = registryKeys();
            try {
                var clock = Clock.systemUTC();
                var factory = new ResolvedAliyunFcSessionApiFactory(reference -> { throw new AssertionError("legacy key read"); },
                        clock, controlledClient(tls, server.getAddress().getPort()));
                var controller = new AliyunFcSessionController(target -> { throw new AssertionError("latest profile was consulted"); }, factory, clock);
                var first = workers.submit(() -> controller.inspect(selector(clock, "sandbox", "fixture-concurrent-id-a")));
                var second = workers.submit(() -> controller.inspect(selector(clock, "sandbox-other", "fixture-concurrent-id-b")));
                assertThat(started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var during = registryKeys();
                during.removeAll(prior);
                assertThat(during).hasSize(2);
                released.countDown();
                assertThat(first.get(6, java.util.concurrent.TimeUnit.SECONDS).state()).isEqualTo(ManagedFunctionSessionState.ACTIVE);
                assertThat(second.get(6, java.util.concurrent.TimeUnit.SECONDS).state()).isEqualTo(ManagedFunctionSessionState.ACTIVE);
                assertThat(observed).hasSize(2);
                assertThat(observed.get("/2023-03-30/functions/sandbox/sessions/lpx-ORIGIN"))
                        .contains("Credential=fixture-concurrent-id-a").doesNotContain("fixture-concurrent-id-b");
                assertThat(observed.get("/2023-03-30/functions/sandbox-other/sessions/lpx-ORIGIN"))
                        .contains("Credential=fixture-concurrent-id-b").doesNotContain("fixture-concurrent-id-a");
                assertThat(registryKeys()).isEqualTo(prior);
            } finally {
                released.countDown();
                server.stop(0);
            }
        }
    }

    private static java.util.Set<String> registryKeys() {
        return com.aliyun.tea.okhttp.ClientHelper.clients.keySet().stream()
                .filter(key -> key.startsWith(HOST + ":-1:saasforge-fc:"))
                .collect(java.util.stream.Collectors.toSet());
    }

    private static ManagedFunctionSessionSelector selector(Clock clock, String function, String credential) {
        var target = target(function);
        var original = new ManagedFunctionControlPlaneProfile("original-profile", ManagedFunctionPlatform.ALIYUN_FC, Set.of(ACCOUNT),
                Set.of("cn-hongkong"), Set.of(function), Set.of("stable"), "old-ref", Duration.ofHours(4),
                Duration.ofMinutes(10), Duration.ofHours(2), true, false, true, true);
        var authority = new ManagedFunctionSessionAuthority() {
            @Override public ManagedFunctionControlPlaneProfile profile() { return original; }
            @Override public String accountId() { return ACCOUNT; }
            @Override public <T> T use(Action action, ManagedFunctionTargetSnapshot selected, String session, WireAction<T> wire) throws Exception {
                try (var keys = new ManagedFunctionControlPlaneCredentials(ACCOUNT, credential.toCharArray(), SECRET.toCharArray(), null)) {
                    return wire.apply(keys, clock.instant().plusSeconds(12), () -> { });
                }
            }
        };
        return new ManagedFunctionSessionSelector(target, "original", SESSION, clock.instant().plusSeconds(10), 1, 2, authority);
    }

    private static ManagedFunctionTargetSnapshot target() {
        return target("sandbox");
    }

    private static ManagedFunctionTargetSnapshot target(String function) {
        return new ManagedFunctionTargetSnapshot("session-target", ManagedFunctionPlatform.ALIYUN_FC,
                ManagedFunctionTransport.DIRECT_HTTP, InvocationMode.SYNC, 1, true, "original-profile", "cn-hongkong",
                function, "stable", URI.create("https://runtime.test/invoke"), ManagedFunctionSessionRouting.header("X-Fc-Session-Id"),
                Duration.ofSeconds(8), "v1");
    }

    private static ManagedFunctionControlPlaneProfile pinnedProfile() {
        return new ManagedFunctionControlPlaneProfile("original-profile", ManagedFunctionPlatform.ALIYUN_FC, Set.of(ACCOUNT),
                Set.of("cn-hongkong"), Set.of("sandbox"), Set.of("stable"), "old-ref", Duration.ofHours(4),
                Duration.ofMinutes(10), Duration.ofHours(2), true, false, true, true);
    }

    private static OkHttpClient controlledClient(ControlledHttpsIdentity tls, int port) throws Exception {
        var keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(tls.keyStorePath())) { keys.load(input, ControlledHttpsIdentity.PASSWORD.toCharArray()); }
        var managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(keys);
        return new OkHttpClient.Builder()
                .sslSocketFactory(tls.sslContext().getSocketFactory(), (X509TrustManager) managers.getTrustManagers()[0])
                .dns(host -> {
                    if (!HOST.equals(host)) throw new java.net.UnknownHostException(host);
                    return List.of(InetAddress.getByName("127.0.0.1"));
                })
                .socketFactory(new SocketFactory() {
                    @Override public Socket createSocket() {
                        return new Socket() {
                            @Override public void connect(SocketAddress endpoint, int timeout) throws java.io.IOException {
                                if (!endpoint.equals(new InetSocketAddress("127.0.0.1", 443))) throw new AssertionError("wire escaped the fixture");
                                super.connect(new InetSocketAddress("127.0.0.1", port), timeout);
                            }
                        };
                    }
                    @Override public Socket createSocket(String host, int port) { throw new UnsupportedOperationException(); }
                    @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) { throw new UnsupportedOperationException(); }
                    @Override public Socket createSocket(InetAddress host, int port) { throw new UnsupportedOperationException(); }
                    @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) { throw new UnsupportedOperationException(); }
                }).build();
    }
}
