package io.saasforge.app.messaging;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.messaging.adapter.runtime.MessagingClientRegistry;
import io.saasforge.messaging.asynctask.AsyncJobMessageHandler;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageConsumerDispatcher;
import io.saasforge.messaging.core.MessageTransportHeaders;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetSelector;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.KafkaConnectionSettings;
import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.core.config.TopicDestination;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingConfigurationErrors;
import io.saasforge.messaging.core.config.service.MessagingConfigurationInspectionService;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.messaging.kafka.KafkaBrokerClientFactory;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.messaging.port.MessagePublisher;
import io.saasforge.messaging.port.config.MessagingConnectionAccessResolver;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import io.saasforge.messaging.port.config.SystemMessageTargetCatalog;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = {SaaSForgeApplication.class, ManagedKafkaBrokerApplicationTest.Fixture.class},
        webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "saasforge.redis.enabled=false", "saasforge.messaging.enabled=true", "saasforge.messaging.outbox.enabled=true",
        "saasforge.messaging.consumer.enabled=true",
        "saasforge.bootstrap.admin.enabled=true",
        "saasforge.bootstrap.admin.execution-id=managed-kafka-fixture",
        "saasforge.verification.code-secret=synthetic-managed-kafka-verification-key"})
class ManagedKafkaBrokerApplicationTest {
    private static final String CHANNEL = "credential-fixture";
    private static final String GLOBAL_CODE = "allowed-kafka";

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
    @Autowired MessageConsumerDispatcher consumerDispatcher;
    @Autowired MessagingTargetResolver targets;
    @Autowired MessagingConnectionAccessResolver accesses;
    @Autowired KafkaBrokerClientFactory kafka;
    @Autowired PlatformTransactionManager transactions;
    @Autowired Receiver receiver;
    @Autowired MessagingNodeIdentity node;
    @Autowired MessagingSubscriptionCatalog subscriptionCatalog;
    @Autowired CredentialBindingService vaultBindings;
    @Autowired AsyncJobService jobs;
    @Autowired io.saasforge.asynctask.core.AsyncJobControlService jobControl;
    @Autowired io.saasforge.asynctask.port.AsyncJobMessagePublisher jobPublisher;
    @MockitoSpyBean AsyncJobMessageHandler jobHandler;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> "Synthetic-Managed-Kafka-Admin-Only");
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @Test
    void realAuthenticationUsesExactAppAndGlobalGenerationsAtProbeSendAndReceive() throws Exception {
        var user = session(1L);
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 814L, 17L);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(815,1,814,'ACTIVE',now(),now(),now()),(816,17,1,'ACTIVE',now(),now(),now())
                """);
        var other = session(814L);
        var appOwner = MetadataOwner.app(user.appId());
        var globalOwner = MetadataOwner.global();
        String password = UUID.randomUUID().toString();
        try (var broker = RealBrokerFixture.authenticatedKafka(password)) {
            var appMaterial = createCredential(user, CredentialScope.app(user.appId()), "kafka-app", password);
            var otherMaterial = createCredential(other, CredentialScope.app(other.appId()), "kafka-other", password);
            var globalMaterial = createCredential(user, CredentialScope.global(), "kafka-global", password);
            var wrong = createCredential(user, CredentialScope.app(user.appId()), "kafka-wrong", "incorrect-synthetic-password");
            var plain = settings(broker, "PLAIN");
            assertThatThrownBy(() -> connections.create(user, appOwner, "app-rollback", "Wrong owner", plain,
                    CredentialUpdate.bind(otherMaterial.id()))).hasMessageContaining("CONFLICT");
            assertThat(jdbc.queryForObject("select count(*) from messaging_connection where code='app-rollback'", Long.class)).isZero();

            var wrongConnection = create(user, appOwner, "wrong-password", plain, wrong.id());
            assertThat(probes.probe(user, appOwner, wrongConnection.root().id(), wrongConnection.revision().id()).connected()).isFalse();
            for (String mechanism : List.of("SCRAM-SHA-256", "SCRAM-SHA-512")) {
                var candidate = create(user, appOwner, mechanism.toLowerCase(java.util.Locale.ROOT), settings(broker, mechanism), appMaterial.id());
                assertThat(probes.probe(user, appOwner, candidate.root().id(), candidate.revision().id()).connected()).isTrue();
            }
            var secondApp = create(other, MetadataOwner.app(other.appId()), "second-app-connection", plain, otherMaterial.id());
            assertThat(probes.probe(other, secondApp.root().owner(), secondApp.root().id(), secondApp.revision().id()).connected()).isTrue();
            var app = create(user, appOwner, "app-connection", plain, appMaterial.id());
            assertThat(probes.probe(user, appOwner, app.root().id(), app.revision().id()).connected()).isTrue();
            assertThatThrownBy(() -> probes.probe(other, appOwner, app.root().id(), app.revision().id())).hasMessageContaining("FORBIDDEN");
            assertThat(jdbc.queryForObject("""
                    select count(*) from messaging_connection_revision where id=? and credential_ciphertext is null
                    """, Long.class, app.revision().id())).isEqualTo(1L);

            var global = create(user, globalOwner, GLOBAL_CODE, plain, globalMaterial.id());
            assertThat(probes.probe(user, globalOwner, global.root().id(), global.revision().id()).connected()).isTrue();
            var active = connections.activate(user, globalOwner, global.root().id(), global.root().versionNo(), global.revision().id());
            String topic = "managed_" + UUID.randomUUID().toString().replace("-", "");
            broker.createTopic(topic);
            var binding = bindings.create(user, appOwner, "global-route", "Global route", CHANNEL,
                    new ConnectionRevisionReference(globalOwner, global.revision().id()), new TopicDestination(topic, null, null),
                    MessagePublishMode.RELIABLE_OUTBOX);
            var oldBinding = bindings.revisions(user, appOwner, binding.id(), 1, 1).items().getFirst();
            var bindingActive = bindings.activate(user, appOwner, binding.id(), binding.versionNo(), oldBinding.id());
            assertThatThrownBy(() -> bindings.create(other, MetadataOwner.app(other.appId()), "denied-global", "Denied", CHANNEL,
                    new ConnectionRevisionReference(globalOwner, global.revision().id()), new TopicDestination(topic, null, null),
                    MessagePublishMode.RELIABLE_OUTBOX)).hasMessageContaining("FORBIDDEN");

            var replacement = createCredential(user, CredentialScope.global(), "kafka-global-new", password);
            var edited = connections.revise(user, globalOwner, active.id(), active.versionNo(), "Global new", plain,
                    CredentialUpdate.bind(replacement.id()));
            var newRevision = connections.revisions(user, globalOwner, active.id(), 1, 1).items().getFirst();
            connections.activate(user, globalOwner, active.id(), edited.versionNo(), newRevision.id());
            var changed = bindings.revise(user, appOwner, binding.id(), bindingActive.versionNo(), "Direct on same topic",
                    new ConnectionRevisionReference(globalOwner, newRevision.id()), new TopicDestination(topic, null, null), MessagePublishMode.DIRECT);
            var newBinding = bindings.revisions(user, appOwner, binding.id(), 1, 1).items().getFirst();
            var directBinding = bindings.activate(user, appOwner, binding.id(), changed.versionNo(), newBinding.id());
            var subscription = subscriptions.create(user, appOwner, "global-subscription", "Global subscription", null,
                    new BindingRevisionReference(appOwner, newBinding.id()),
                    new SubscriptionSettings(CHANNEL, "credential-workers", null, null, MessagingInitialPosition.EARLIEST, 1));
            var subscriptionRevision = subscriptions.revisions(user, appOwner, subscription.id(), 1, 1).items().getFirst();
            var receiving = subscriptions.activate(user, appOwner, subscription.id(), subscription.versionNo(), subscriptionRevision.id());

            var originalPin = new io.saasforge.messaging.core.MessageTargetReference(appOwner, oldBinding.id(),
                    global.root().id(), global.revision().id());
            var pinned = publisher.publish(command(user, MessageTargetSelector.admitted(originalPin)));
            await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> assertThat(receiver.frames).contains(pinned));
            assertThat(jdbc.queryForObject("""
                    select published_connection_revision_id from messaging_consume_log where message_id=?
                    """, Long.class, pinned.messageId())).isEqualTo(global.revision().id());

            var rolledBack = new TransactionTemplate(transactions).execute(status -> {
                var envelope = publisher.publish(command(user, MessageTargetSelector.admitted(originalPin)));
                status.setRollbackOnly();
                return envelope;
            });
            assertThat(jdbc.queryForObject("select count(*) from messaging_outbox_message where message_id=?", Long.class,
                    rolledBack.messageId())).isZero();

            var newPin = new io.saasforge.messaging.core.MessageTargetReference(appOwner, newBinding.id(),
                    global.root().id(), newRevision.id());
            var direct = new TransactionTemplate(transactions).execute(status ->
                    publisher.publish(command(user, MessageTargetSelector.admitted(newPin))));
            await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> assertThat(receiver.frames).contains(direct));

            var slot = subscriptionCatalog.resolve(node, receiving);
            var receivingAccess = accesses.resolveSubscription(node, slot);
            assertRevokedReceiveRace(user, replacement, pinned, slot, receivingAccess);

            var stopped = subscriptions.disable(user, appOwner, receiving.id(), receiving.versionNo());
            assertThatThrownBy(receivingAccess.checkGeneration()::run).isInstanceOf(RuntimeException.class);
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject("""
                    select count(*) from messaging_subscription_observation where subscription_id=? and state in ('STOPPED','FAILED')
                    """,Long.class,stopped.id())).isPositive());

            var parked = publisher.publish(command(user, MessageTargetSelector.admitted(originalPin)));
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(jdbc.queryForObject("""
                    select status from messaging_outbox_message where message_id=?
                    """,String.class,parked.messageId())).isEqualTo("SENT"));
            assertThat(receiver.frames).doesNotContain(parked);

            var target = targets.restore(pinned.executionScope(), pinned.tenantId(), pinned.sourceAppId(), pinned.target());
            try (var secondNode = new MessagingClientRegistry(List.of(kafka), accesses, Clock.systemUTC(), 3, Duration.ofMinutes(1))) {
                secondNode.send(target, pinned);
                var oldAccess = accesses.resolve(target, pinned);
                credentials.changeStatus(user, globalMaterial.scope(), globalMaterial.id(), globalMaterial.versionNo(), CredentialStatus.REVOKED);
                vaultBindings.unbindScoped(user, globalMaterial.scope(), oldAccess.key().generation().bindingId(), 0L);
                assertThatThrownBy(oldAccess::admit).hasMessageContaining("CREDENTIAL");
                assertThatThrownBy(() -> secondNode.send(target, pinned)).isInstanceOf(RuntimeException.class);
            }

            var lastMaterial = createCredential(user, CredentialScope.global(), "kafka-global-final", password);
            var liveRoot = connections.get(user, globalOwner, global.root().id());
            var lastDraft = connections.revise(user, globalOwner, liveRoot.id(), liveRoot.versionNo(), "Receiving after retirement", plain,
                    CredentialUpdate.bind(lastMaterial.id()));
            var lastRevision = connections.revisions(user, globalOwner, liveRoot.id(), 1, 1).items().getFirst();
            connections.activate(user, globalOwner, liveRoot.id(), lastDraft.versionNo(), lastRevision.id());
            var lastBinding = bindings.revise(user, appOwner, binding.id(), directBinding.versionNo(), "Current receive route",
                    new ConnectionRevisionReference(globalOwner, lastRevision.id()), new TopicDestination(topic, null, null), MessagePublishMode.DIRECT);
            var lastBindingRevision = bindings.revisions(user, appOwner, binding.id(), 1, 1).items().getFirst();
            bindings.activate(user, appOwner, binding.id(), lastBinding.versionNo(), lastBindingRevision.id());
            var lastSubscription = subscriptions.revise(user, appOwner, stopped.id(), stopped.versionNo(), "New receive generation", null,
                    new BindingRevisionReference(appOwner, lastBindingRevision.id()), subscriptionRevision.settings());
            var lastSubscriptionRevision = subscriptions.revisions(user, appOwner, stopped.id(), 1, 1).items().getFirst();
            subscriptions.activate(user, appOwner, stopped.id(), lastSubscription.versionNo(), lastSubscriptionRevision.id());
            await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> assertThat(receiver.frames).contains(parked));

            assertJobProvenanceBeforeCredentialAdmission(user, appOwner, app, broker, password);
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_use_log l join credential_binding b on b.id=l.binding_id
                    where b.consumer_type='MESSAGING_KAFKA' and l.execution_scope='PLATFORM'
                        and l.source_app_id is null and l.execution_tenant_id=1
                    """, Long.class)).isPositive();
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_use_log l join credential_binding b on b.id=l.binding_id
                    where b.consumer_type='MESSAGING_KAFKA' and l.execution_scope='APP'
                        and l.source_app_id=1 and l.execution_tenant_id=17
                    """, Long.class)).isPositive();
        }
    }

    private void assertRevokedReceiveRace(SecurityContext user, io.saasforge.credential.core.model.CredentialRecord receiving,
            MessageEnvelope oldFrame, io.saasforge.messaging.core.ResolvedSubscription slot, ConnectionAccess receivingAccess) throws Exception {
        var prechecked = new CountDownLatch(1);
        var continueFrame = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var admission = workers.submit(() -> {
                receivingAccess.checkGeneration().run();
                prechecked.countDown();
                if (!continueFrame.await(5, TimeUnit.SECONDS)) throw new AssertionError("test latch expired");
                accesses.admitFrame(node, slot, receivingAccess, oldFrame);
                return null;
            });
            try {
                assertThat(prechecked.await(5, TimeUnit.SECONDS)).isTrue();
                credentials.changeStatus(user, receiving.scope(), receiving.id(), receiving.versionNo(), CredentialStatus.REVOKED);
            } finally { continueFrame.countDown(); }
            assertThatThrownBy(() -> admission.get(5, TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class)
                    .hasCauseInstanceOf(RuntimeException.class);
        }
    }

    private void assertJobProvenanceBeforeCredentialAdmission(SecurityContext user, MetadataOwner owner, Saved app,
            RealBrokerFixture broker, String password) throws Exception {
        var connection = connections.activate(user, owner, app.root().id(), app.root().versionNo(), app.revision().id());
        String topic = "jobproof_" + UUID.randomUUID().toString().replace("-", "");
        broker.createTopic(topic);
        var binding = bindings.create(user, owner, "managed-job-route", "Job proof", "async-job",
                new ConnectionRevisionReference(owner, app.revision().id()), new TopicDestination(topic, null, null),
                MessagePublishMode.RELIABLE_OUTBOX);
        var bindingRevision = bindings.revisions(user, owner, binding.id(), 1, 1).items().getFirst();
        var active = bindings.activate(user, owner, binding.id(), binding.versionNo(), bindingRevision.id());
        bindings.setDefault(user, owner, binding.id(), active.versionNo());
        var subscription = subscriptions.create(user, owner, "managed-job-worker", "Job worker", null,
                new BindingRevisionReference(owner, bindingRevision.id()),
                new SubscriptionSettings("async-job", "job-proof-workers", null, null, MessagingInitialPosition.EARLIEST, 1));
        var body = subscriptions.revisions(user, owner, subscription.id(), 1, 1).items().getFirst();
        var registered = subscriptions.activate(user, owner, subscription.id(), subscription.versionNo(), body.id());
        var slot = subscriptionCatalog.resolve(node, registered);
        var retained = accesses.resolveSubscription(node, slot);
        var job = waitingJob(user);
        var next = waitingJob(user);
        var pin = new MessageTargetReference(owner, bindingRevision.id(), connection.id(), app.revision().id());
        String jobKey = "async-job:" + job.jobId();
        String nextKey = "async-job:" + next.jobId();
        var local = new ConnectionAccess(connection.id(), app.revision().id(), owner, app.revision().settings(),
                () -> new BrokerCredentials("USERNAME_PASSWORD", "fixture", password));
        var physical = targets.restore(job.executionScope(), job.tenantId(), job.sourceAppId(), pin).channel();
        try (var producer = kafka.openProducer(local)) {
            jobPublisher.publish(job);
            awaitJobReceipt(jobKey);
            var delivered = org.mockito.ArgumentCaptor.forClass(MessageEnvelope.class);
            org.mockito.Mockito.verify(jobHandler, org.mockito.Mockito.atLeastOnce()).handle(delivered.capture());
            var original = delivered.getAllValues().stream().filter(frame -> jobKey.equals(frame.messageKey())).findFirst().orElseThrow();
            String replayReference = frameReference(original.messageId(), body.id(), app.revision().id());
            long priorUses = credentialUses(replayReference);

            jobControl.cancel(job.tenantId(), job.sourceAppId(), job.jobId());
            assertThat(jobControl.deleteTerminal(job.tenantId(), job.sourceAppId(), job.jobId())).isTrue();
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_id=?", Long.class, job.jobId())).isZero();
            assertThat(jdbc.queryForObject("select count(*) from messaging_async_job_target where job_id=?", Long.class, job.jobId())).isZero();
            producer.send(original, physical);
            jobPublisher.publish(next);
            awaitJobReceipt(nextKey);
            org.mockito.Mockito.verify(jobHandler, org.mockito.Mockito.times(1))
                    .handle(org.mockito.ArgumentMatchers.argThat(frame -> frame != null && original.messageId().equals(frame.messageId())));
            assertThat(credentialUses(replayReference)).isEqualTo(priorUses);
            assertThat(jdbc.queryForObject("select frame_digest from messaging_consume_log where message_id=?",String.class,original.messageId()))
                    .matches("[0-9a-f]{64}");
            var originalHeaders = MessageTransportHeaders.transportHeaders(original);
            for (var field : List.of("createdAt","messageType","payload")) {
                var changedHeaders = new java.util.LinkedHashMap<>(originalHeaders);
                String changedPayload = original.payload();
                switch (field) {
                    case "createdAt" -> changedHeaders.put(field,original.createdAt().plusNanos(1).toString());
                    case "messageType" -> changedHeaders.put(field,"altered");
                    case "payload" -> changedPayload = "{\"jobId\":\"" + next.jobId() + "\"}";
                    default -> throw new AssertionError(field);
                }
                var changed = MessageTransportHeaders.envelope(original.brokerType(),changedHeaders,changedPayload);
                assertThatThrownBy(() -> consumerDispatcher.receive(changed,slot.receiveContext(),
                        () -> { throw new AssertionError("changed receipt cannot admit"); },
                        () -> { throw new AssertionError("changed receipt cannot acknowledge"); }))
                        .hasMessage("MESSAGE_CONSUME_RECEIPT_MISMATCH");
            }

            var nextDelivery = org.mockito.ArgumentCaptor.forClass(MessageEnvelope.class);
            org.mockito.Mockito.verify(jobHandler, org.mockito.Mockito.atLeastOnce()).handle(nextDelivery.capture());
            var dispatched = nextDelivery.getAllValues().stream().filter(frame -> nextKey.equals(frame.messageKey())).findFirst().orElseThrow();
            var withoutOutbox = new MessageEnvelope(dispatched.executionScope(), "job-proof-no-outbox", dispatched.channelCode(),
                    dispatched.messageKey(), dispatched.brokerType(), dispatched.tenantId(), dispatched.sourceAppId(), dispatched.traceId(),
                    dispatched.headers(), dispatched.payload(), dispatched.createdAt(), dispatched.target());
            assertThatThrownBy(() -> jobHandler.requireProvenance(withoutOutbox)).hasMessage("MQ_TASK_FRAME_PROVENANCE_MISMATCH");

            var forged = new MessageEnvelope(ExecutionScope.APP, "job-proof-invalid", "async-job", jobKey,
                    io.saasforge.messaging.core.MessageBrokerType.KAFKA, next.tenantId(), next.sourceAppId(), next.traceId(),
                    Map.of("messageType", "async-job"), "{\"jobId\":\"" + next.jobId() + "\"}", Instant.now(), pin);
            producer.send(forged, physical);
            await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                    org.mockito.Mockito.verify(jobHandler, org.mockito.Mockito.atLeastOnce())
                            .requireProvenance(org.mockito.ArgumentMatchers.argThat(frame -> frame != null && forged.messageId().equals(frame.messageId()))));
            org.mockito.Mockito.verify(jobHandler, org.mockito.Mockito.never())
                    .handle(org.mockito.ArgumentMatchers.argThat(frame -> frame != null && forged.messageId().equals(frame.messageId())));
            assertThat(credentialUses(frameReference(forged.messageId(), body.id(), app.revision().id()))).isZero();
        }
        retained.checkGeneration().run();
        subscriptions.disable(user, owner, registered.id(), registered.versionNo());
        assertThatThrownBy(retained.checkGeneration()::run).isInstanceOf(RuntimeException.class);
    }

    private io.saasforge.asynctask.core.AsyncJob waitingJob(SecurityContext user) {
        return jobs.submitWaitingInput(new SubmitAsyncJobCommand(1L, user.appId(), "credential-fixture-job",
                "fixture", "job", Map.of(), 3, UUID.randomUUID().toString(), AsyncJobTriggerMode.MQ, 0, null),
                AsyncJobRequester.system(), "Wait for test fixture");
    }

    private void awaitJobReceipt(String key) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(jdbc.queryForList("""
                select c.status from messaging_consume_log c join messaging_outbox_message o on o.message_id=c.message_id
                where o.message_key=? and o.status='SENT'
                """, String.class, key)).containsExactly("SUCCEEDED"));
    }

    private long credentialUses(String reference) {
        return jdbc.queryForObject("select count(*) from credential_use_log where execution_reference=?", Long.class, reference);
    }

    private static String frameReference(String messageId, Long subscriptionRevision, Long connectionRevision) {
        return "messaging:frame:" + Sha256Digests.framed(messageId, subscriptionRevision.toString(), connectionRevision.toString());
    }

    private SecurityContext session(Long appId) {
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(admin, 1L, apps.requireAppContext(appId));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private io.saasforge.credential.core.model.CredentialRecord createCredential(SecurityContext user,
            CredentialScope scope, String code, String password) {
        return credentials.create(user, new CreateCredentialCommand(scope, code, code,
                new CredentialMaterial.UsernamePassword("fixture", password), null));
    }

    private Saved create(SecurityContext user, MetadataOwner owner, String code, KafkaConnectionSettings settings, Long credentialId) {
        var root = connections.create(user, owner, code, code, settings, CredentialUpdate.bind(credentialId));
        return new Saved(root, connections.revisions(user, owner, root.id(), 1, 1).items().getFirst());
    }

    private static KafkaConnectionSettings settings(RealBrokerFixture broker, String mechanism) {
        return new KafkaConnectionSettings(List.of(broker.address()), "SASL_PLAINTEXT", mechanism, Duration.ofSeconds(7));
    }

    private static MessagePublishCommand command(SecurityContext user, MessageTargetSelector selector) {
        return new MessagePublishCommand(ExecutionScope.APP, CHANNEL, UUID.randomUUID().toString(), 17L, user.appId(),
                "managed-kafka-fixture", Map.of(), "{}", selector);
    }

    private record Saved(MessagingConnection root, MessagingConnectionRevision revision) { }

    static final class Receiver implements MessageHandler {
        final LinkedBlockingQueue<MessageEnvelope> frames = new LinkedBlockingQueue<>();
        @Override public String consumerCode() { return CHANNEL; }
        @Override public String channelCode() { return CHANNEL; }
        @Override public void handle(MessageEnvelope envelope) { frames.add(envelope); }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixture {
        @Bean Receiver fixtureReceiver() { return new Receiver(); }
        @Bean MessagingChannelDefinition fixtureChannel() { return new MessagingChannelDefinition(CHANNEL, false); }
        @Bean SystemMessageTargetCatalog fixtureGlobalTarget() {
            return new SystemMessageTargetCatalog() {
                @Override
                public void requireGlobalConnectionUse(SecurityContext context, MetadataOwner owner, String channel, MessagingConnection connection) {
                    require(owner.appId(), channel, connection);
                }

                @Override
                public void requireGlobalConnectionExecution(ExecutionScope scope, Long tenantId, Long appId, String channel, MessagingConnection connection) {
                    if (scope != ExecutionScope.APP || !Long.valueOf(17).equals(tenantId)) throw MessagingConfigurationErrors.forbidden();
                    require(appId, channel, connection);
                }

                @Override
                public void requireGlobalConnectionSubscription(MessagingNodeIdentity node, MetadataOwner owner, String channel, MessagingConnection connection) {
                    if (!node.workerGroup().equals("default")) throw MessagingConfigurationErrors.forbidden();
                    require(owner.appId(), channel, connection);
                }

                private void require(Long appId, String channel, MessagingConnection connection) {
                    if (!Long.valueOf(1).equals(appId) || !CHANNEL.equals(channel) || !GLOBAL_CODE.equals(connection.code())) {
                        throw MessagingConfigurationErrors.forbidden();
                    }
                }
            };
        }
    }
}
