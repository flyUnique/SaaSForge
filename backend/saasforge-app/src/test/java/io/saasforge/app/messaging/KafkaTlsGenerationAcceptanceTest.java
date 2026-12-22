package io.saasforge.app.messaging;

import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessagingProbeRegistry;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.kafka.KafkaBrokerClientFactory;
import io.saasforge.metadata.MetadataOwner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** An owned Kafka TLS listener and a trust store scoped to the test JVM. */
class KafkaTlsGenerationAcceptanceTest {
    @TempDir Path directory;
    private static final String PASSWORD = "fixture-store-only";

    @Test
    void realTlsHonorsHostnameAndStopsNewHandshakesForRetiredGeneration() throws Exception {
        var keyStore = directory.resolve("broker.p12");
        var certificate = directory.resolve("broker.crt");
        var trustStore = directory.resolve("trust.p12");
        keytool("-genkeypair", "-alias", "broker", "-keyalg", "RSA", "-dname", "CN=127.0.0.1",
                "-ext", "SAN=IP:127.0.0.1", "-validity", "1", "-keystore", keyStore.toString());
        keytool("-exportcert", "-alias", "broker", "-file", certificate.toString(), "-keystore", keyStore.toString());
        keytool("-importcert", "-alias", "broker", "-file", certificate.toString(), "-keystore", trustStore.toString(), "-noprompt");

        var previous = new LinkedHashMap<String, String>();
        Map.of("javax.net.ssl.trustStore", trustStore.toString(), "javax.net.ssl.trustStorePassword", PASSWORD,
                "javax.net.ssl.trustStoreType", "PKCS12").forEach((name, value) -> previous.put(name, System.setProperty(name, value)));
        try (var broker = RealBrokerFixture.tlsKafka(Files.readAllBytes(keyStore), PASSWORD); var probes = new MessagingProbeRegistry(1)) {
            var live = new AtomicBoolean(true);
            var handshakes = new AtomicInteger();
            Runnable check = () -> {
                handshakes.incrementAndGet();
                if (!live.get()) throw new IllegalStateException("generation retired");
            };
            var factory = new KafkaBrokerClientFactory();
            var valid = access(broker.address(), check);
            probes.probe(factory, valid);
            assertThat(handshakes.get()).isPositive();
            String mismatch = broker.address().replace("127.0.0.1", "localhost");
            assertThatThrownBy(() -> probes.probe(factory, access(mismatch, check))).hasMessage("Kafka metadata probe failed");
            live.set(false);
            int previousCount = handshakes.get();
            assertThatThrownBy(() -> probes.probe(factory, valid)).hasMessage("Kafka metadata probe failed");
            assertThat(handshakes.get()).isGreaterThan(previousCount);
        } finally {
            previous.forEach((name, value) -> {
                if (value == null) System.clearProperty(name); else System.setProperty(name, value);
            });
        }
    }

    private static ConnectionAccess access(String address, Runnable check) {
        var settings = new KafkaConnectionSettings(List.of(address), "SSL", "NONE", Duration.ofSeconds(4));
        var local = new ConnectionAccess(701L, 702L, MetadataOwner.app(11L), settings, BrokerCredentials::none);
        return new ConnectionAccess(local.key(), settings, local.lease(), check);
    }

    private void keytool(String... options) throws Exception {
        var command = new java.util.ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(options));
        command.addAll(List.of("-storetype", "PKCS12", "-storepass", PASSWORD));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try {
            assertThat(process.waitFor(15, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).as(new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).isZero();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
