package io.saasforge.app.credential.upgrade;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import com.tencentcloudapi.common.http.HttpConnection;
import com.tencentcloudapi.ocr.v20181119.OcrClient;
import io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistration;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.autoconfigure.OcrProviderAutoConfiguration;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.FilterType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import javax.sql.DataSource;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class LegacyNativeOcrWirePostgresTest {
    private static final String KEY = "controlled-legacy-ocr-key";
    private static final String SECRET = "controlled-legacy-ocr-secret";
    private static final OcrProvider.OcrProviderRequest REQUEST = new OcrProvider.OcrProviderRequest(
            OcrRecognitionType.GENERAL_TEXT, URI.create("https://images.example.test/input.png"), "input.png", "image/png");

    @TestConfiguration(proxyBeanMethods = false)
    @ComponentScan(basePackageClasses = NativeOcrProviderRegistration.class, useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*\\.LegacyOcrDispatchAuthority"))
    static class OldApp {}

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void alreadyOpenedRawAdaptersCannotReachSupplierAfterTheirCutover(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image); var peer = new Peer()) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            flyway.migrate();
            var oldContext = SSLContext.getDefault();
            String oldStore = System.getProperty("javax.net.ssl.trustStore");
            String oldPassword = System.getProperty("javax.net.ssl.trustStorePassword");
            try {
                SSLContext.setDefault(peer.identity.sslContext());
                System.setProperty("javax.net.ssl.trustStore", peer.identity.keyStorePath().toString());
                System.setProperty("javax.net.ssl.trustStorePassword", ControlledHttpsIdentity.PASSWORD);
                oldApp(source, peer).run(app -> {
                    assertThat(app).hasNotFailed();
                    var registry = app.getBean(OcrProviderRegistry.class);
                    var aliyun = registry.require("aliyun");
                    var tencent = registry.require("tencent");
                    var volcengine = registry.require("volcengine");
                    var huawei = registry.require("huawei");
                    var sdk = (OcrClient) ReflectionTestUtils.getField(tencent, "client");
                    var profile = sdk.getClientProfile();
                    profile.getHttpProfile().setEndpoint(peer.origin.getRawAuthority());
                    // The legacy Tencent SDK initializes its transport before a profile can be changed.
                    var connection = (HttpConnection) ReflectionTestUtils.getField(sdk, "httpConnection");
                    connection.setHttpClient(new okhttp3.OkHttpClient.Builder()
                            .sslSocketFactory(peer.identity.sslContext().getSocketFactory(), peer.trust).build());
                    assertWired(peer, List.of(aliyun, tencent, volcengine, huawei));

                    var sdkCutover = prepare(source, new NativeOcrProviderAdoptionFactory().create(new CredentialAdoptionEnvironment(Map.of(
                            "OCR_ENABLED", "true", "OCR_ALIYUN_ENDPOINT", peer.origin.getRawAuthority(),
                            "OCR_ALIYUN_ACCESS_KEY_ID", KEY, "OCR_ALIYUN_ACCESS_KEY_SECRET", SECRET,
                            "OCR_TENCENT_SECRET_ID", KEY, "OCR_TENCENT_SECRET_KEY", SECRET))));
                    assertCutoverWaitsForWire(peer, aliyun, sdkCutover);
                    assertCutover(sdkCutover);
                    assertFenced(peer, List.of(aliyun, tencent));
                    assertWired(peer, List.of(volcengine, huawei));

                    assertCutover(prepare(source, signedSource(peer.origin)));
                    assertFenced(peer, List.of(volcengine, huawei));
                    assertThat(registry.require("huawei")).isSameAs(huawei);
                });
            } finally {
                SSLContext.setDefault(oldContext);
                restoreProperty("javax.net.ssl.trustStore", oldStore);
                restoreProperty("javax.net.ssl.trustStorePassword", oldPassword);
            }
        }
    }

    private static ApplicationContextRunner oldApp(DataSource source, Peer peer) {
        return new ApplicationContextRunner().withUserConfiguration(OldApp.class)
                .withConfiguration(AutoConfigurations.of(OcrProviderAutoConfiguration.class))
                .withBean(DataSource.class, () -> source)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues("saasforge.ocr.enabled=true", "saasforge.ocr.provider=aliyun", "saasforge.ocr.request-timeout=8s",
                        "saasforge.ocr.aliyun.endpoint=" + peer.origin.getRawAuthority(),
                        "saasforge.ocr.aliyun.access-key-id=" + KEY, "saasforge.ocr.aliyun.access-key-secret=" + SECRET,
                        "saasforge.ocr.tencent.secret-id=" + KEY, "saasforge.ocr.tencent.secret-key=" + SECRET,
                        "saasforge.ocr.volcengine.endpoint=" + peer.origin, "saasforge.ocr.volcengine.access-key-id=" + KEY,
                        "saasforge.ocr.volcengine.secret-access-key=" + SECRET,
                        "saasforge.ocr.huawei.endpoint=" + peer.origin, "saasforge.ocr.huawei.project-id=controlled-project",
                        "saasforge.ocr.huawei.access-key-id=" + KEY, "saasforge.ocr.huawei.secret-access-key=" + SECRET);
    }

    private static CredentialAdoptionSource signedSource(URI origin) {
        return new NativeOcrProviderAdoptionFactory.Signed().create(new CredentialAdoptionEnvironment(Map.of(
                "OCR_ENABLED", "true", "OCR_VOLCENGINE_ENDPOINT", origin.toString(),
                "OCR_VOLCENGINE_ACCESS_KEY_ID", KEY, "OCR_VOLCENGINE_SECRET_ACCESS_KEY", SECRET,
                "OCR_HUAWEI_ENDPOINT", origin.toString(), "OCR_HUAWEI_PROJECT_ID", "controlled-project",
                "OCR_HUAWEI_ACCESS_KEY_ID", KEY, "OCR_HUAWEI_SECRET_ACCESS_KEY", SECRET, "OCR_REQUEST_TIMEOUT", "8s")));
    }

    private record Cutover(CredentialConsumerAdoptionCommand command, CredentialConsumerAdoptionCommand.Manifest manifest,
            Long attempt) {
        CredentialConsumerAdoptionCommand.Report run() {
            return command.run(Phase.CUTOVER, manifest, proof(), attempt);
        }
    }

    private static Cutover prepare(DataSource source, CredentialAdoptionSource adapter) {
        var manifest = new CredentialConsumerAdoptionCommand.Manifest(adapter.inventory(new JdbcTemplate(source)).stream()
                .map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        var command = FileParseDeliveryAdoptionFixture.command(source, adapter);
        var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
        assertThat(staged.state()).as(staged.code()).isEqualTo("STAGED");
        Long attempt = Long.valueOf(staged.attemptId());
        assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        return new Cutover(command, manifest, attempt);
    }

    private static void assertCutover(Cutover cutover) {
        var result = cutover.run();
        assertThat(result.state()).as(result.code()).isEqualTo("CUTOVER");
    }

    private static void assertCutoverWaitsForWire(Peer peer, OcrProvider provider, Cutover cutover) throws Exception {
        var received = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        peer.beforeReply.set(() -> {
            received.countDown();
            try {
                if (!release.await(7, TimeUnit.SECONDS)) throw new IllegalStateException("Controlled OCR peer gate expired");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Controlled OCR peer interrupted");
            }
        });
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            var reply = worker.submit(() -> catchThrowable(() -> provider.recognize(REQUEST)));
            try {
                assertThat(received.await(7, TimeUnit.SECONDS)).isTrue();
                assertThat(cutover.run().code()).isEqualTo("ADOPTION_ALREADY_RUNNING");
            } finally {
                release.countDown();
            }
            assertThat(reply.get(7, TimeUnit.SECONDS)).isInstanceOf(ProviderException.class);
        }
    }

    private static void assertWired(Peer peer, List<OcrProvider> providers) {
        int before = peer.wires.size();
        for (var provider : providers) {
            int position = peer.wires.size();
            var failure = catchThrowable(() -> provider.recognize(REQUEST));
            assertThat(peer.wires).as("Controlled wire for %s (%s)", provider.providerCode(),
                    failure instanceof ProviderException error ? error.errorCode() : "completed").hasSize(position + 1);
        }
        assertThat(peer.wires.subList(before, peer.wires.size())).containsExactlyElementsOf(
                providers.stream().map(OcrProvider::providerCode).toList());
    }

    private static void assertFenced(Peer peer, List<OcrProvider> providers) {
        int before = peer.wires.size();
        var failures = providers.stream().map(provider -> catchThrowable(() -> provider.recognize(REQUEST))).toList();
        assertThat(peer.wires).hasSize(before);
        assertThat(failures).allSatisfy(failure -> assertThat(failure).isInstanceOfSatisfying(ProviderException.class,
                denied -> assertThat(denied.errorCode()).isEqualTo("OCR_LEGACY_CREDENTIAL_CUTOVER")));
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) System.clearProperty(key);
        else System.setProperty(key, value);
    }

    private static final class Peer implements AutoCloseable {
        private final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of("localhost"));
        private final HttpsServer server;
        private final URI origin;
        private final X509TrustManager trust;
        private final List<String> wires = new CopyOnWriteArrayList<>();
        private final AtomicReference<Runnable> beforeReply = new AtomicReference<>();

        Peer() throws Exception {
            var keys = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(identity.keyStorePath())) {
                keys.load(input, ControlledHttpsIdentity.PASSWORD.toCharArray());
            }
            var trustFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trustFactory.init(keys);
            trust = (X509TrustManager) trustFactory.getTrustManagers()[0];
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));
            server.createContext("/", exchange -> {
                try (exchange) {
                    exchange.getRequestBody().readAllBytes();
                    var headers = exchange.getRequestHeaders();
                    if (headers.getFirst("Authorization") != null) {
                        if (headers.getFirst("x-acs-action") != null) wires.add("aliyun");
                        else if (headers.getFirst("x-tc-action") != null) wires.add("tencent");
                        else if (exchange.getRequestURI().getPath().startsWith("/v2/")) wires.add("huawei");
                        else wires.add("volcengine");
                    } else wires.add("unsigned");
                    var pause = beforeReply.getAndSet(null);
                    if (pause != null) pause.run();
                    byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(403, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
            origin = URI.create("https://localhost:" + server.getAddress().getPort());
        }

        @Override public void close() {
            server.stop(0);
            identity.close();
        }
    }
}
