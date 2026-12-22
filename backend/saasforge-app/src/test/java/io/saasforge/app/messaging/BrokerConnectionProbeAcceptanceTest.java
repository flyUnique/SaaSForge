package io.saasforge.app.messaging;

import com.rabbitmq.client.ConnectionFactory;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessagingProbeRegistry;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import io.saasforge.messaging.core.config.RocketMqConnectionSettings;
import io.saasforge.messaging.kafka.KafkaBrokerClientFactory;
import io.saasforge.messaging.rabbitmq.RabbitBrokerClientFactory;
import io.saasforge.messaging.rocketmq.RocketMqBrokerClientFactory;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** Real read-only handshakes. Does not claim publish/consume, ACL/TLS or multi-process acceptance. */
class BrokerConnectionProbeAcceptanceTest {
    @Test void kafkaProbeReadsClusterMetadataFromItsOwnConnection() throws Exception {
        try (var broker=new RealBrokerFixture("kafka"); var probes = new MessagingProbeRegistry(1)) {
            var access=new ConnectionAccess(101L,102L,MetadataOwner.app(11L),
                    new KafkaConnectionSettings(List.of(broker.address()),"PLAINTEXT","NONE",Duration.ofSeconds(3)),BrokerCredentials::none);
            probes.probe(new KafkaBrokerClientFactory(), access);
        }
    }
    @Test void rocketProbeReadsNameServerClusterMetadataFromItsOwnConnection() throws Exception {
        try (var broker=new RealBrokerFixture("rocketmq"); var probes = new MessagingProbeRegistry(1)) {
            var access=new ConnectionAccess(201L,202L,MetadataOwner.app(11L),
                    new RocketMqConnectionSettings(List.of(broker.address()),"probe-producer",false,MessagingCredentialKind.NONE,Duration.ofSeconds(3)),BrokerCredentials::none);
            probes.probe(new RocketMqBrokerClientFactory(), access);
        }
    }
    @Test
    void rabbitProbeAuthenticatesTheExplicitVhostAndRejectsWrongCredentials() {
        String host = "127.0.0.1";
        String username = "fixture";
        String vhost = "/";
        String secret = UUID.randomUUID().toString();
        try (var broker = new GenericContainer<>("rabbitmq:3.13-management-alpine").withExposedPorts(5672)
                .withEnv("RABBITMQ_DEFAULT_USER", username)
                .withEnv("RABBITMQ_DEFAULT_PASS", secret)
                .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                        new com.github.dockerjava.api.model.PortBinding(
                                com.github.dockerjava.api.model.Ports.Binding.bindIpAndPort(host, 0),
                                new com.github.dockerjava.api.model.ExposedPort(5672))))
                .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));
             var probes = new MessagingProbeRegistry(1)) {
            broker.start();
            int port = broker.getMappedPort(5672);
            awaitRabbitVhost(host, port, vhost, username, secret);

            var settings = new RabbitConnectionSettings(List.of(host + ":" + port), vhost, false, Duration.ofSeconds(3));
            var factory = new RabbitBrokerClientFactory();
            probes.probe(factory, new ConnectionAccess(301L, 302L, MetadataOwner.app(11L), settings,
                    () -> new BrokerCredentials("USERNAME_PASSWORD", username, secret)));
            assertThatThrownBy(() -> probes.probe(factory, new ConnectionAccess(301L, 303L, MetadataOwner.app(11L), settings,
                    () -> new BrokerCredentials("USERNAME_PASSWORD", username, "wrong-synthetic-secret"))))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    private static void awaitRabbitVhost(String host, int port, String vhost, String username, String secret) {
        var readiness = new ConnectionFactory();
        readiness.setHost(host);
        readiness.setPort(port);
        readiness.setVirtualHost(vhost);
        readiness.setUsername(username);
        readiness.setPassword(secret);
        readiness.setConnectionTimeout(1000);
        readiness.setHandshakeTimeout(1000);
        readiness.setAutomaticRecoveryEnabled(false);
        await("RabbitMQ fixture AMQP authentication")
                .atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(250))
                .ignoreExceptionsMatching(failure -> failure instanceof IOException || failure instanceof TimeoutException)
                .untilAsserted(() -> {
                    try (var connection = readiness.newConnection("fixture-readiness")) {
                        assertThat(connection.isOpen()).isTrue();
                    }
                });
    }
}
