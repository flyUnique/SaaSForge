package io.saasforge.app.messaging;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobMessagePublisher;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.messaging.adapter.runtime.MessagingClientRegistry;
import io.saasforge.messaging.adapter.runtime.MessagingSubscriptionCoordinator;
import io.saasforge.messaging.asynctask.AsyncJobMessageHandler;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.MessageTargetSelector;
import io.saasforge.messaging.core.MessageTransportHeaders;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.BrokerDestinationSettings;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.RabbitConnectionSettings;
import io.saasforge.messaging.core.config.RabbitDestination;
import io.saasforge.messaging.core.config.RocketMqConnectionSettings;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.core.config.TopicDestination;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.BrokerProducerHandle;
import io.saasforge.messaging.port.MessagePublisher;
import io.saasforge.messaging.port.config.MessagingConnectionAccessResolver;
import io.saasforge.messaging.port.config.MessagingManagedCredentialPort;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.rocketmq.client.exception.MQBrokerException;
import org.apache.rocketmq.remoting.protocol.ResponseCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.AbstractConnectionFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.net.InetAddress;
import java.net.ServerSocket;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = {SaaSForgeApplication.class, ManagedKafkaBrokerApplicationTest.Fixture.class},
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "saasforge.redis.enabled=false", "saasforge.messaging.enabled=true", "saasforge.messaging.outbox.enabled=true",
        "saasforge.messaging.outbox.retry-delay=1s",
        "saasforge.messaging.consumer.enabled=true", "saasforge.messaging.consumer.worker-group=credential-fixture",
        "saasforge.bootstrap.admin.enabled=true",
        "saasforge.bootstrap.admin.execution-id=managed-native-broker-fixture",
        "saasforge.verification.code-secret=synthetic-native-broker-verification-key"})
class ManagedNativeBrokerApplicationTest {
    private static final String CHANNEL = "credential-fixture";
    private static final String VHOST = "/isolated";

    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");

    @Autowired JdbcTemplate jdbc;
    @Autowired IamAuthenticationService authentication;
    @Autowired RefreshSessionService sessions;
    @Autowired AppContextResolver apps;
    @Autowired CredentialManagementService credentials;
    @Autowired MessagingConnectionService connections;
    @Autowired MessagingConfigurationInspectionService probes;
    @Autowired MessagingBindingService bindings;
    @Autowired MessagingSubscriptionService subscriptions;
    @Autowired MessagePublisher publisher;
    @Autowired MessagingTargetResolver targets;
    @Autowired MessagingConnectionAccessResolver accesses;
    @Autowired MessagingManagedCredentialPort managedCredentials;
    @Autowired List<BrokerClientFactory> factories;
    @Autowired ManagedKafkaBrokerApplicationTest.Receiver receiver;
    @Autowired MessagingNodeIdentity node;
    @Autowired MessagingSubscriptionCatalog catalog;
    @Autowired AsyncJobService jobs;
    @Autowired AsyncJobMessagePublisher jobPublisher;
    @MockitoSpyBean AsyncJobMessageHandler jobHandler;
    @MockitoSpyBean MessagingSubscriptionCoordinator coordinator;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> "Synthetic-Native-Broker-Admin-Only");
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @BeforeEach
    void registerSecondScope() throws Exception {
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 824L, 27L);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(825,1,824,'ACTIVE',now(),now(),now()),(826,27,1,'ACTIVE',now(),now(),now()) on conflict do nothing
                """);
    }

    @Test
    void rocketUsesTypedAclOnTheActualBrokerAndDeniesCachedSendAfterDurableRevocation() throws Exception {
        var caller = session(1L);
        var other = session(824L);
        String secret = UUID.randomUUID().toString();
        try (var broker = RealBrokerFixture.authenticatedRocketMq("fixture-app", secret)) {
            String topic = "native_acl_" + UUID.randomUUID().toString().replace("-", "");
            broker.createTopic(topic);
            var good = credential(caller, "rocket-good", new CredentialMaterial.RocketMqAcl("fixture-app", secret));
            var wrong = credential(caller, "rocket-wrong", new CredentialMaterial.RocketMqAcl("fixture-app", "wrong-synthetic-credential"));
            var wrongType = credential(caller, "rocket-wrong-type", new CredentialMaterial.UsernamePassword("fixture-app", secret));
            var wrongOwner = credential(other, "rocket-other", new CredentialMaterial.RocketMqAcl("fixture-app", secret));
            var settings = new RocketMqConnectionSettings(List.of(broker.address()), "fixture-publisher", false,
                    MessagingCredentialKind.ACCESS_KEY, Duration.ofSeconds(5));
            assertThatThrownBy(() -> create(caller, "rocket-wrong-protocol", settings, CredentialUpdate.bind(wrongType.id())))
                    .isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> create(caller, "rocket-wrong-owner", settings, CredentialUpdate.bind(wrongOwner.id())))
                    .isInstanceOf(RuntimeException.class);
            var active = create(caller, "rocket-typed", settings, CredentialUpdate.bind(good.id()));
            var bad = create(caller, "rocket-bad", settings, CredentialUpdate.bind(wrong.id()));
            assertThat(probes.probe(caller, bad.root().owner(), bad.root().id(), bad.revision().id()).connected()).isTrue();
            var destination = new TopicDestination(topic, "work", null);
            var pin = bind(caller, active, "rocket-work", destination);
            var wrongPin = bind(caller, bad, "rocket-bad-work", destination);
            var subscription = subscriptions.create(caller, active.root().owner(), "rocket-work", "Rocket work", CHANNEL,
                    new BindingRevisionReference(pin.bindingOwner(), pin.bindingRevisionId()),
                    new SubscriptionSettings(CHANNEL, "acl-workers", null, null, MessagingInitialPosition.EARLIEST, 1));
            var revision = subscriptions.revisions(caller, subscription.owner(), subscription.id(), 1, 1).items().getFirst();
            subscriptions.activate(caller, subscription.owner(), subscription.id(), subscription.versionNo(), revision.id());

            var published = publish(caller, pin);
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(receiver.frames).contains(published));
            assertThat(broker.establishedRocketConnections()).isPositive();
            var badMessage = new MessageEnvelope(ExecutionScope.APP, UUID.randomUUID().toString(), CHANNEL, "bad-acl",
                    settings.brokerType(), 27L, caller.appId(), "native-broker-fixture", Map.of(), "{}", Instant.now(), wrongPin);
            var badTarget = target(badMessage);
            var nativeFactory = factories.stream().filter(factory -> factory.brokerType() == settings.brokerType()).findFirst().orElseThrow();
            try (var rejected = nativeFactory.openProducer(accesses.resolve(badTarget, badMessage))) {
                assertThatThrownBy(() -> rejected.send(badMessage, badTarget.channel())).satisfies(failure -> {
                    var brokerFailure = brokerFailure(failure);
                    assertThat(brokerFailure.getResponseCode()).isEqualTo(ResponseCode.SYSTEM_ERROR);
                    assertThat(brokerFailure.getErrorMessage()).contains("Check signature failed");
                });
            }
            try (var rejectedRegistry = isolatedRegistry()) {
                assertThatThrownBy(() -> rejectedRegistry.send(badTarget, badMessage)).hasMessage("MESSAGING_BROKER_OPERATION_FAILED");
            }
            assertRocketAdmittedSendSurvivesRevocation(caller, good, broker, nativeFactory, published);
            assertThat(jdbc.queryForObject("select connection_revision_id from messaging_outbox_message where message_id=?",
                    Long.class, published.messageId())).isEqualTo(pin.connectionRevisionId());
            assertThat(jdbc.queryForObject("select count(*) from messaging_consume_log where message_id=? and status='SUCCEEDED'",
                    Long.class, published.messageId())).isEqualTo(1L);
            assertThat(receiver.frames).doesNotContain(badMessage);
        }
    }

    private void assertRocketAdmittedSendSurvivesRevocation(SecurityContext caller, CredentialRecord good,
            RealBrokerFixture broker, BrokerClientFactory nativeFactory, MessageEnvelope published) throws Exception {
        var admitted = new CountDownLatch(1);
        var continueSend = new CountDownLatch(1);
        var hold = new AtomicBoolean();
        var intercepted = org.mockito.Mockito.mock(BrokerClientFactory.class, org.mockito.AdditionalAnswers.delegatesTo(nativeFactory));
        org.mockito.Mockito.doAnswer(call -> {
            ConnectionAccess access = call.getArgument(0);
            Consumer<BrokerProducerHandle> own = call.getArgument(1);
            nativeFactory.openProducer(access, nativeHandle -> own.accept(new BrokerProducerHandle() {
                @Override public void send(MessageEnvelope envelope, MessageChannel channel) {
                    if (hold.compareAndSet(true, false)) {
                        admitted.countDown();
                        try {
                            if (!continueSend.await(15, TimeUnit.SECONDS)) throw new AssertionError("RocketMQ send latch timed out");
                        } catch (InterruptedException failure) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(failure);
                        }
                    }
                    nativeHandle.send(envelope, channel);
                }
                @Override public void close() { nativeHandle.close(); }
            }));
            return null;
        }).when(intercepted).openProducer(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        var target = target(published);
        try (var isolated = new MessagingClientRegistry(List.of(intercepted), accesses, Clock.systemUTC(), 5, Duration.ofMinutes(1));
                var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            isolated.send(target, published);
            hold.set(true);
            var sending = executor.submit(() -> isolated.send(target, published));
            try {
                assertThat(admitted.await(10, TimeUnit.SECONDS)).isTrue();
                credentials.changeStatus(caller, good.scope(), good.id(), good.versionNo(), CredentialStatus.REVOKED);
                isolated.evictIdle();
                assertThatThrownBy(() -> isolated.send(target, published)).isInstanceOf(RuntimeException.class);
            } finally { continueSend.countDown(); }
            sending.get(15, TimeUnit.SECONDS);
            org.mockito.Mockito.verify(intercepted).openProducer(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
            await().atMost(Duration.ofSeconds(12)).untilAsserted(() -> {
                isolated.evictIdle();
                assertThat(broker.establishedRocketConnections()).isZero();
            });
        }
    }

    @Test
    void rabbitUsesSeparateNativeAndReadOnlyHttpAccountsAndPreservesConfirmsAndDeduplication() throws Exception {
        var caller = session(1L);
        var other = session(824L);
        String password = UUID.randomUUID().toString();
        String managerPassword = UUID.randomUUID().toString();
        try (var rabbit = new GenericContainer<>("rabbitmq:3.13-management-alpine").withExposedPorts(5672, 15672)
                .withEnv("RABBITMQ_DEFAULT_USER", "fixture-admin").withEnv("RABBITMQ_DEFAULT_PASS", password)
                .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                        new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", 0), new ExposedPort(5672)),
                        new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", 0), new ExposedPort(15672))))
                .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1))) {
            rabbit.start();
            ctl(rabbit, "add_vhost", VHOST);
            ctl(rabbit, "set_permissions", "-p", VHOST, "fixture-admin", ".*", ".*", ".*");
            ctl(rabbit, "add_user", "topology-reader", managerPassword);
            ctl(rabbit, "set_user_tags", "topology-reader", "management");
            ctl(rabbit, "set_permissions", "-p", VHOST, "topology-reader", "^$", "^$", ".*");

            String broker = "127.0.0.1:" + rabbit.getMappedPort(5672);
            String management = "http://127.0.0.1:" + rabbit.getMappedPort(15672);
            var settings = new RabbitConnectionSettings(List.of(broker), VHOST, false, Duration.ofSeconds(5), management);
            var amqp = credential(caller, "rabbit-amqp", new CredentialMaterial.UsernamePassword("fixture-admin", password));
            var http = credential(caller, "rabbit-http", new CredentialMaterial.UsernamePassword("topology-reader", managerPassword));
            var invalid = credential(caller, "rabbit-http-wrong", new CredentialMaterial.UsernamePassword("topology-reader", "incorrect-test-password"));
            var otherApp = credential(other, "rabbit-other", new CredentialMaterial.UsernamePassword("fixture-admin", password));
            assertThatThrownBy(() -> create(caller, "rabbit-missing", settings, CredentialUpdate.bind(amqp.id())))
                    .hasMessageContaining("CONFLICT");
            assertThatThrownBy(() -> create(caller, "rabbit-wrong-owner", settings, CredentialUpdate.bind(otherApp.id(), http.id())))
                    .hasMessageContaining("CONFLICT");
            var saved = create(caller, "rabbit-real", settings, CredentialUpdate.bind(amqp.id(), http.id()));
            var wrongHttp = create(caller, "rabbit-wrong-http", settings, CredentialUpdate.bind(amqp.id(), invalid.id()));
            var wrongVhost = create(caller, "rabbit-wrong-vhost",
                    new RabbitConnectionSettings(List.of(broker), "/absent", false, Duration.ofSeconds(5)),
                    CredentialUpdate.bind(amqp.id()));
            assertThat(probes.probe(caller, saved.root().owner(), saved.root().id(), saved.revision().id()).connected()).isTrue();
            assertRabbitFailoverReachesRealVhost(caller, amqp, broker);
            assertThat(probes.probe(caller, wrongHttp.root().owner(), wrongHttp.root().id(), wrongHttp.revision().id()).connected()).isTrue();
            assertThat(probes.probe(caller, wrongVhost.root().owner(), wrongVhost.root().id(), wrongVhost.revision().id()).connected()).isFalse();
            assertThatThrownBy(() -> connections.revise(caller, saved.root().owner(), saved.root().id(), saved.root().versionNo(),
                    "Drift", new RabbitConnectionSettings(List.of(broker), VHOST, false, Duration.ofSeconds(5), "http://127.0.0.1:1"),
                    CredentialUpdate.keep())).hasMessageContaining("CONFLICT");
            assertThatThrownBy(() -> connections.revise(caller, saved.root().owner(), saved.root().id(), saved.root().versionNo(),
                    "Drift", new RabbitConnectionSettings(List.of(broker), "/different", false, Duration.ofSeconds(5), management),
                    CredentialUpdate.keep())).hasMessageContaining("CONFLICT");

            String exchange = "managed.rabbit.work";
            String key = "work";
            var pin = bind(caller, saved, "rabbit-work", new RabbitDestination(exchange, key));
            var subscription = subscriptions.create(caller, saved.root().owner(), "rabbit-work", "Rabbit work", CHANNEL,
                    new BindingRevisionReference(pin.bindingOwner(), pin.bindingRevisionId()),
                    new SubscriptionSettings(CHANNEL, null, "managed-workers", key, MessagingInitialPosition.NONE, 1));
            var revision = subscriptions.revisions(caller, subscription.owner(), subscription.id(), 1, 1).items().getFirst();
            var owner = new com.rabbitmq.client.ConnectionFactory();
            owner.setHost("127.0.0.1");
            owner.setPort(rabbit.getMappedPort(5672));
            owner.setUsername("fixture-admin");
            owner.setPassword(password);
            owner.setVirtualHost(VHOST);
            owner.setAutomaticRecoveryEnabled(false);
            try (var admin = owner.newConnection(); var topology = admin.createChannel()) {
                topology.exchangeDeclare(exchange, "direct", true);
                topology.queueDeclare(revision.physicalQueue(), true, false, false, null);
                topology.queueBind(revision.physicalQueue(), exchange, key);
            }
            assertWrongRabbitManagementCredential(caller, wrongHttp, owner, exchange, key);
            var active = subscriptions.activate(caller, subscription.owner(), subscription.id(), subscription.versionNo(), revision.id());
            var sent = publish(caller, pin);
            String connectionName = "mq-" + saved.root().id() + "-" + saved.revision().id();
            await().atMost(Duration.ofSeconds(12)).untilAsserted(() ->
                    assertThat(connectionNames(management, password)).contains(connectionName));
            await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> assertThat(receiver.frames).extracting(MessageEnvelope::messageId).contains(sent.messageId()));

            var receiving = accesses.resolveSubscription(node, catalog.resolve(node, active));
            assertThat(receiving.key().managementGeneration().bindingId()).isNotEqualTo(receiving.key().generation().bindingId());
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_use_log l join credential_binding b on b.id=l.binding_id
                    where b.id=? and b.use_purpose='BROKER_TOPOLOGY_READ' and l.execution_scope='PLATFORM'
                        and l.source_app_id is null and l.execution_tenant_id=1
                    """, Long.class, receiving.key().managementGeneration().bindingId())).isPositive();

            assertNativeJobAndReplay(caller, saved, owner, amqp, http, managerPassword, management, password);
            try (var isolated = isolatedRegistry()) {
                isolated.send(target(sent), sent);
                await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> assertThat(jdbc.queryForObject("""
                        select status from messaging_outbox_message where message_id=?
                        """, String.class, sent.messageId())).isEqualTo("SENT"));
                assertThatThrownBy(receiving.checkGeneration()::run).isInstanceOf(RuntimeException.class);
                isolated.send(target(sent), sent);
                credentials.changeStatus(caller, amqp.scope(), amqp.id(), amqp.versionNo(), CredentialStatus.REVOKED);
                assertThatThrownBy(() -> isolated.send(target(sent), sent)).isInstanceOf(RuntimeException.class);
                await().atMost(Duration.ofSeconds(12)).untilAsserted(() -> {
                    isolated.evictIdle();
                    assertThat(connectionNames(management, password)).doesNotContain(connectionName);
                });
            }
            assertThat(receiver.frames.stream().filter(frame -> sent.messageId().equals(frame.messageId()))).hasSize(1);
        }
    }

    private void assertRabbitFailoverReachesRealVhost(SecurityContext caller, CredentialRecord amqp, String broker) throws Exception {
        try (var first = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
                var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            first.setSoTimeout(5_000);
            var settings = new RabbitConnectionSettings(List.of("127.0.0.1:" + first.getLocalPort(), broker),
                    VHOST, false, Duration.ofSeconds(5));
            var saved = create(caller, "rabbit-failover", settings, CredentialUpdate.bind(amqp.id()));
            var access = managedCredentials.access(saved.revision(), new MessagingManagedCredentialPort.Probe(caller));
            var factory = factories.stream().filter(value -> value.brokerType() == settings.brokerType()).findFirst().orElseThrow();
            CachingConnectionFactory cache = ReflectionTestUtils.invokeMethod(factory, "connectionFactory", access);
            cache.setAddressShuffleMode(AbstractConnectionFactory.AddressShuffleMode.NONE);
            try {
                var rejectedFirst = executor.submit(() -> {
                    try (var peer = first.accept()) {
                        peer.setSoTimeout(5_000);
                        return peer.getInputStream().read();
                    }
                });
                assertThat(cache.createConnection().isOpen()).isTrue();
                assertThat(rejectedFirst.get(5, TimeUnit.SECONDS)).isEqualTo((int) 'A');
            } finally { cache.destroy(); }
        }
    }

    private void assertWrongRabbitManagementCredential(SecurityContext caller, Saved wrongHttp,
            com.rabbitmq.client.ConnectionFactory topologyFactory, String exchange, String key) throws Exception {
        var pin = bind(caller, wrongHttp, "rabbit-http-invalid", new RabbitDestination(exchange, key));
        var root = subscriptions.create(caller, wrongHttp.root().owner(), "rabbit-http-invalid", "Rabbit HTTP invalid", CHANNEL,
                new BindingRevisionReference(pin.bindingOwner(), pin.bindingRevisionId()),
                new SubscriptionSettings(CHANNEL, null, "invalid-http-workers", key, MessagingInitialPosition.NONE, 1));
        var revision = subscriptions.revisions(caller, root.owner(), root.id(), 1, 1).items().getFirst();
        try (var nativeConnection = topologyFactory.newConnection(); var topology = nativeConnection.createChannel()) {
            topology.queueDeclare(revision.physicalQueue(), true, false, false, null);
            topology.queueBind(revision.physicalQueue(), exchange, key);
        }
        var active = subscriptions.activate(caller, root.owner(), root.id(), root.versionNo(), revision.id());
        try {
            var resolved = catalog.resolve(node, active);
            var factory = factories.stream().filter(candidate -> candidate.brokerType() == wrongHttp.revision().settings().brokerType())
                    .findFirst().orElseThrow();
            try (var consumer = factory.openConsumer(accesses.resolveSubscription(node, resolved), resolved,
                    (frame, actual) -> { throw new AssertionError("unauthorized management account reached AMQP consumption"); })) {
                assertThatThrownBy(consumer::startPolling).hasMessage("RabbitMQ Binding lookup failed");
                assertThat(consumer.isReady()).isFalse();
            }
        } finally {
            subscriptions.disable(caller, active.owner(), active.id(), active.versionNo());
        }
    }

    private void assertNativeJobAndReplay(SecurityContext caller, Saved connection, com.rabbitmq.client.ConnectionFactory topologyFactory,
            CredentialRecord amqp, CredentialRecord http, String managerPassword, String management, String adminPassword) throws Exception {
        var owner = connection.root().owner();
        String exchange = "managed.rabbit.job";
        String key = "job";
        var root = bindings.create(caller, owner, "rabbit-job-route", "Rabbit Job route", "async-job",
                new ConnectionRevisionReference(owner, connection.revision().id()), new RabbitDestination(exchange, key),
                MessagePublishMode.RELIABLE_OUTBOX);
        var binding = bindings.revisions(caller, owner, root.id(), 1, 1).items().getFirst();
        var active = bindings.activate(caller, owner, root.id(), root.versionNo(), binding.id());
        var defaultBinding = bindings.setDefault(caller, owner, root.id(), active.versionNo());
        var subscription = subscriptions.create(caller, owner, "rabbit-job-worker", "Rabbit Job worker", CHANNEL,
                new BindingRevisionReference(owner, binding.id()),
                new SubscriptionSettings("async-job", null, "rabbit-job-workers", key, MessagingInitialPosition.NONE, 1));
        var revision = subscriptions.revisions(caller, owner, subscription.id(), 1, 1).items().getFirst();
        try (var nativeConnection = topologyFactory.newConnection(); var topology = nativeConnection.createChannel()) {
            topology.exchangeDeclare(exchange, "direct", true);
            topology.queueDeclare(revision.physicalQueue(), true, false, false, null);
            topology.queueBind(revision.physicalQueue(), exchange, key);
        }
        var activeSubscription = subscriptions.activate(caller, owner, subscription.id(), subscription.versionNo(), revision.id());

        var job = waitingJob(caller);
        jobPublisher.publish(job);
        awaitJobReceipt(job);
        var captured = org.mockito.ArgumentCaptor.forClass(MessageEnvelope.class);
        org.mockito.Mockito.verify(jobHandler, org.mockito.Mockito.atLeastOnce()).handle(captured.capture());
        var original = captured.getAllValues().stream().filter(frame -> frame.messageKey().equals("async-job:" + job.jobId()))
                .findFirst().orElseThrow();
        assertThat(original.headers()).containsKeys("spring_returned_message_correlation", "spring_listener_return_correlation");
        var publisherHeaders = MessageTransportHeaders.publisherHeaderIdentity(original.brokerType(), original.headers());
        var replay = new MessageEnvelope(original.executionScope(), original.messageId(), original.channelCode(), original.messageKey(),
                original.brokerType(), original.tenantId(), original.sourceAppId(), original.traceId(), publisherHeaders,
                original.payload(), original.createdAt(), original.target());
        String frameRef = "messaging:frame:" + Sha256Digests.framed(original.messageId(), revision.id().toString(),
                connection.revision().id().toString());
        var priorUses = jdbc.queryForList("""
                select admission_phase from credential_use_log where execution_reference=? order by id
                """, String.class, frameRef);
        assertThat(priorUses).containsExactly("ADMITTED", "DISPATCH_ADMITTED");
        try (var independent = isolatedRegistry()) {
            independent.send(target(replay), replay);
        }
        var next = waitingJob(caller);
        jobPublisher.publish(next);
        awaitJobReceipt(next);
        org.mockito.Mockito.verify(jobHandler, org.mockito.Mockito.times(1)).handle(
                org.mockito.ArgumentMatchers.argThat(frame -> frame != null && original.messageId().equals(frame.messageId())));
        assertThat(jdbc.queryForList("""
                select admission_phase from credential_use_log where execution_reference=? order by id
                """, String.class, frameRef)).isEqualTo(priorUses);
        assertThat(jdbc.queryForObject("select frame_digest from messaging_consume_log where message_id=?", String.class, replay.messageId()))
                .isEqualTo(MessageTransportHeaders.frameDigest(replay));
        assertManagementRevocationDuringFirstDelivery(caller, connection, defaultBinding, activeSubscription, revision,
                new RabbitDestination(exchange, key), amqp, http, managerPassword, management, adminPassword);
    }

    private void assertManagementRevocationDuringFirstDelivery(SecurityContext caller, Saved connection, MessagingBinding binding,
            MessagingSubscription subscription, MessagingSubscriptionRevision oldRevision, RabbitDestination destination,
            CredentialRecord amqp, CredentialRecord http, String managerPassword, String management, String adminPassword) throws Exception {
        var owner = connection.root().owner();
        var oldAccess = accesses.resolveSubscription(node, catalog.resolve(node, subscription));
        var managementGeneration = oldAccess.key().managementGeneration();
        org.mockito.Mockito.doNothing().when(coordinator).invalidateBinding(owner, managementGeneration.bindingId(),
                managementGeneration.bindingGeneration());

        var physical = rabbitManagementList(management, adminPassword, "/api/consumers").valueStream()
                .filter(consumer -> oldRevision.physicalQueue().equals(consumer.path("queue").path("name").asText()))
                .map(consumer -> consumer.path("channel_details").path("connection_name").asText())
                .findFirst().orElseThrow();
        assertThat(physical).isNotBlank();
        var job = waitingJob(caller);
        var firstFrame = new AtomicReference<MessageEnvelope>();
        var snapshotTaken = new CountDownLatch(1);
        var continueAdmission = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            MessageEnvelope frame = call.getArgument(0);
            if (!TransactionSynchronizationManager.isActualTransactionActive()
                    && ("async-job:" + job.jobId()).equals(frame.messageKey()) && firstFrame.compareAndSet(null, frame)) {
                snapshotTaken.countDown();
                if (!continueAdmission.await(10, TimeUnit.SECONDS)) throw new AssertionError("frame admission latch timed out");
            }
            return call.callRealMethod();
        }).when(jobHandler).requireProvenance(org.mockito.ArgumentMatchers.any());
        try {
            jobPublisher.publish(job);
            assertThat(snapshotTaken.await(20, TimeUnit.SECONDS)).isTrue();
            credentials.changeStatus(caller, http.scope(), http.id(), http.versionNo(), CredentialStatus.REVOKED);
        } finally {
            continueAdmission.countDown();
        }
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(rabbitManagementList(management, adminPassword, "/api/connections").valueStream()
                        .map(value -> value.path("name").asText())).doesNotContain(physical));
        org.mockito.Mockito.verify(coordinator, org.mockito.Mockito.atLeastOnce()).invalidateBinding(owner,
                managementGeneration.bindingId(), managementGeneration.bindingGeneration());
        var frame = firstFrame.get();
        assertThat(jdbc.queryForObject("select count(*) from messaging_consume_log where message_id=?",
                Long.class, frame.messageId())).isZero();
        String staleFrame = "messaging:frame:" + Sha256Digests.framed(frame.messageId(), oldRevision.id().toString(),
                connection.revision().id().toString());
        assertThat(jdbc.queryForObject("select count(*) from credential_use_log where execution_reference=?",
                Long.class, staleFrame)).isZero();
        org.mockito.Mockito.verify(jobHandler, org.mockito.Mockito.never()).handle(
                org.mockito.ArgumentMatchers.argThat(message -> message != null && frame.messageId().equals(message.messageId())));

        var next = credential(caller, "rabbit-http-replacement", new CredentialMaterial.UsernamePassword("topology-reader", managerPassword));
        var draft = connections.revise(caller, owner, connection.root().id(), connection.root().versionNo(), "New management credential",
                connection.revision().settings(), CredentialUpdate.bind(amqp.id(), next.id()));
        var nextConnection = connections.revisions(caller, owner, draft.id(), 1, 1).items().getFirst();
        connections.activate(caller, owner, draft.id(), draft.versionNo(), nextConnection.id());
        var nextBinding = bindings.revise(caller, owner, binding.id(), binding.versionNo(), binding.name(),
                new ConnectionRevisionReference(owner, nextConnection.id()), destination, MessagePublishMode.RELIABLE_OUTBOX);
        var nextBindingRevision = bindings.revisions(caller, owner, nextBinding.id(), 1, 1).items().getFirst();
        bindings.activate(caller, owner, nextBinding.id(), nextBinding.versionNo(), nextBindingRevision.id());
        var nextSubscription = subscriptions.revise(caller, owner, subscription.id(), subscription.versionNo(), subscription.name(),
                subscription.workerGroup(), new BindingRevisionReference(owner, nextBindingRevision.id()), oldRevision.settings());
        var nextRevision = subscriptions.revisions(caller, owner, nextSubscription.id(), 1, 1).items().getFirst();
        assertThat(nextRevision.physicalQueue()).isEqualTo(oldRevision.physicalQueue());
        subscriptions.activate(caller, owner, nextSubscription.id(), nextSubscription.versionNo(), nextRevision.id());
        awaitJobReceipt(job);
        assertThat(jdbc.queryForMap("""
                select connection_revision_id,published_connection_revision_id from messaging_consume_log where message_id=?
                """, frame.messageId())).containsEntry("connection_revision_id", nextConnection.id())
                .containsEntry("published_connection_revision_id", connection.revision().id());
    }

    private AsyncJob waitingJob(SecurityContext caller) {
        return jobs.submitWaitingInput(new SubmitAsyncJobCommand(1L, caller.appId(), "credential-fixture-job",
                "fixture", "job", Map.of(), 3, UUID.randomUUID().toString(), AsyncJobTriggerMode.MQ, 0, null),
                AsyncJobRequester.system(), "Wait for test fixture");
    }

    private void awaitJobReceipt(AsyncJob job) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForList("""
                select c.status from messaging_consume_log c join messaging_outbox_message o on o.message_id=c.message_id
                where o.message_key=? and o.status='SENT'
                """, String.class, "async-job:" + job.jobId())).containsExactly("SUCCEEDED"));
    }

    private static List<String> connectionNames(String management, String password) throws Exception {
        return rabbitManagementList(management, password, "/api/connections").valueStream()
                .map(connection -> connection.path("client_properties").path("connection_name").asText()).toList();
    }

    private static JsonNode rabbitManagementList(String management, String password, String path) throws Exception {
        try (var client = java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            String basic = java.util.Base64.getEncoder().encodeToString(
                    ("fixture-admin:" + password).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(management + path))
                    .header("Authorization", "Basic " + basic).timeout(Duration.ofSeconds(3)).GET().build();
            var response = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return new tools.jackson.databind.json.JsonMapper().readTree(response.body());
        }
    }

    private static MQBrokerException brokerFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof MQBrokerException broker) return broker;
        }
        throw new AssertionError("Expected an actual RocketMQ Broker reply", failure);
    }

    private static void ctl(GenericContainer<?> rabbit, String... command) throws Exception {
        var args = new java.util.ArrayList<>(List.of("rabbitmqctl", "-q"));
        args.addAll(List.of(command));
        assertThat(rabbit.execInContainer(args.toArray(String[]::new)).getExitCode()).as(command[0]).isZero();
    }

    private SecurityContext session(Long appId) {
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(admin, 1L, apps.requireAppContext(appId));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private CredentialRecord credential(SecurityContext caller, String code, CredentialMaterial material) {
        return credentials.create(caller, new CreateCredentialCommand(CredentialScope.app(caller.appId()), code, code, material, null));
    }

    private Saved create(SecurityContext caller, String code, BrokerConnectionSettings settings, CredentialUpdate update) {
        var owner = MetadataOwner.app(caller.appId());
        var root = connections.create(caller, owner, code, code, settings, update);
        var revision = connections.revisions(caller, owner, root.id(), 1, 1).items().getFirst();
        assertThat(revision.credential()).isNull();
        return new Saved(connections.activate(caller, owner, root.id(), root.versionNo(), revision.id()), revision);
    }

    private MessageTargetReference bind(SecurityContext caller, Saved saved, String code, BrokerDestinationSettings destination) {
        var owner = saved.root().owner();
        var root = bindings.create(caller, owner, code, code, CHANNEL, new ConnectionRevisionReference(owner, saved.revision().id()),
                destination, MessagePublishMode.RELIABLE_OUTBOX);
        var revision = bindings.revisions(caller, owner, root.id(), 1, 1).items().getFirst();
        bindings.activate(caller, owner, root.id(), root.versionNo(), revision.id());
        return new MessageTargetReference(owner, revision.id(), saved.root().id(), saved.revision().id());
    }

    private MessageEnvelope publish(SecurityContext caller, MessageTargetReference pin) {
        return publisher.publish(new MessagePublishCommand(ExecutionScope.APP, CHANNEL, UUID.randomUUID().toString(), 27L, caller.appId(),
                "managed-native-broker-fixture", Map.of(), "{}", MessageTargetSelector.admitted(pin)));
    }

    private io.saasforge.messaging.core.ResolvedMessageTarget target(MessageEnvelope envelope) {
        return targets.restore(envelope.executionScope(), envelope.tenantId(), envelope.sourceAppId(), envelope.target());
    }

    private MessagingClientRegistry isolatedRegistry() {
        return new MessagingClientRegistry(factories, accesses, Clock.systemUTC(), 5, Duration.ofMinutes(1));
    }

    private record Saved(MessagingConnection root, MessagingConnectionRevision revision) { }
}
