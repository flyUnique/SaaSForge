package io.saasforge.app.credential.storage;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.smtp.ManagedSmtpCredentials;
import io.saasforge.app.notification.email.FileModuleEmailAttachmentAdapter;
import io.saasforge.app.notification.email.NotificationAttachmentStorageProof;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.file.adapter.storage.ManagedObjectStoragePort;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.notification.application.email.EmailAttachmentSnapshot;
import io.saasforge.notification.application.email.EmailChannelPayloadCodec;
import io.saasforge.notification.application.email.EmailChannelPayloadSnapshot;
import io.saasforge.notification.application.email.EmailContentType;
import io.saasforge.notification.application.email.EmailSignatureMode;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.EmailAttachmentAccess;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.ControlledSmtpServer;
import io.saasforge.testsupport.PlatformSchemaFixture;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

class NotificationStorageApplicationPostgresTest {
    private static final long SECOND_APP = 870L;
    private static final long SECOND_TENANT = 872L;
    private static final Set<String> TEXT = Set.of("text/plain");
    private static final byte[] CONTENT = "exact notification attachment".getBytes(StandardCharsets.UTF_8);

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void ownedNotificationJobReadsItsAttachmentFromNativeStorage(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image); var minio = new OwnedMinioFixture();
                var peer = new CountingStoragePeer(URI.create(minio.endpoint())); var smtp = new ControlledSmtpServer()) {
            database.start();
            var fixture = new StorageFixture(new Target(MybatisPlusIdGenerator.nextId(), "MINIO", minio.bucket(),
                    peer.endpoint(), "us-east-1", "us-east-1"));
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class, FixtureConfiguration.class)
                    .initializers(context -> context.getBeanFactory().registerSingleton("notificationStorageFixture", fixture))
                    .web(WebApplicationType.NONE).run(
                            "--spring.datasource.url=" + database.getJdbcUrl(),
                            "--spring.datasource.username=" + database.getUsername(),
                            "--spring.datasource.password=" + database.getPassword(),
                            "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                            "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=notification-storage-fixture",
                            "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-Notification-Storage",
                            "--saasforge.credential.keyring.active-version=test",
                            "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                            "--saasforge.verification.code-secret=synthetic-test-verification-code-secret",
                            "--saasforge.notification.email.enabled=true", "--saasforge.notification.email.owner-scope=APP",
                            "--saasforge.notification.email.owner-app-id=1", "--saasforge.notification.email.host=127.0.0.1",
                            "--saasforge.notification.email.connection-id=1",
                            "--saasforge.notification.email.ssl-enabled=false", "--saasforge.notification.email.provider-code=fixture-smtp",
                            "--saasforge.notification.email.port=" + smtp.port())) {
                var user = session(app);
                var credentials = app.getBean(CredentialManagementService.class);
                app.getBean(StorageWriteLifecycle.class).registerTarget(fixture.target(),
                        Execution.platform(user.tenantId(), "notification-storage-fixture-registration"));
                var storage = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), "notification-storage",
                        "Notification attachment storage", new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                app.getBean(ManagedStorageCredentials.class).bind(user, fixture.target().revisionId(), storage.id());
                var smtpCredentials = app.getBean(ManagedSmtpCredentials.class);
                var selection = smtpCredentials.selection(user);
                var mail = credentials.create(user, new CreateCredentialCommand(CredentialScope.app(user.appId()), "notification-mail",
                        "Notification mail", new CredentialMaterial.UsernamePassword(ControlledSmtpServer.USERNAME, ControlledSmtpServer.PASSWORD), null));
                smtpCredentials.select(user, selection.connectionId(), selection.connectionRevision(), mail.id());

                var notifications = app.getBean(NotificationRepository.class);
                var jdbc = app.getBean(JdbcTemplate.class);
                installScope(jdbc, SECOND_APP, user.tenantId());
                installScope(jdbc, user.appId(), SECOND_TENANT);
                var nativePort = app.getBean(AutoCloseableManagedStorage.class).storage();
                var original = new AtomicReference<FileStorageOperation>();
                var rejected = new AtomicReference<FileStorageOperation>();
                var sharedRead = new AtomicReference<FileStorageOperation>();
                var selectedWireCount = new AtomicInteger();
                var rejectedWireCount = new AtomicInteger();
                var probing = new ThreadLocal<Boolean>();
                doAnswer(call -> {
                    if (Boolean.TRUE.equals(probing.get())) return call.callRealMethod();
                    FileStorageOperation operation = call.getArgument(0);
                    if (original.compareAndSet(null, operation)) {
                        probing.set(true);
                        try {
                            selectedWireCount.set(peer.connections());
                            rejectInvalidUses(app, user, operation);
                            assertThat(peer.connections()).as("native connections during invalid proof probes")
                                    .isEqualTo(selectedWireCount.get());
                        } finally {
                            probing.remove();
                        }
                    } else if (rejected.compareAndSet(null, operation)) {
                        rejectedWireCount.set(peer.connections());
                        revokeBindingAfterInitialAdmission(app, operation);
                    } else {
                        sharedRead.set(operation);
                    }
                    return call.callRealMethod();
                }).when(nativePort).openObjectBounded(any(FileStorageOperation.class), anyString(), anyInt());

                var selected = schedule(app, user, user, notifications, false);
                assertSent(smtp, complete(app, notifications, selected));
                assertThat(original.get().systemProof()).isInstanceOf(NotificationAttachmentStorageProof.class);
                var selectedProof = (NotificationAttachmentStorageProof) original.get().systemProof();
                assertDispatch(jdbc, storage.id(), selectedProof, user.tenantId());
                assertThat(peer.connections()).as("native connection for the approved exact read")
                        .isEqualTo(selectedWireCount.get() + 1);
                assertThat(smtp.connections()).isEqualTo(1);

                var revocable = schedule(app, user, user, notifications, false);
                var failed = complete(app, notifications, revocable);
                assertThat(failed.providerErrorCode()).isEqualTo("EMAIL_ATTACHMENT_UNAVAILABLE");
                var rejectedProof = (NotificationAttachmentStorageProof) rejected.get().systemProof();
                assertThat(phases(jdbc, rejectedProof.reference())).containsExactly("ADMITTED", "DENIED");
                assertThat(peer.connections()).as("native connections after the binding was revoked").isEqualTo(rejectedWireCount.get());
                assertThat(smtp.connections()).isEqualTo(1);

                var runtime = SecurityContext.systemExecution(app.getBean(IamTenantService.class).requireActiveTenantContext(SECOND_TENANT),
                        user.appContext(), user.traceId(), "notification-static-fixture");
                var shared = schedule(app, user, runtime, notifications, true);
                assertSent(smtp, complete(app, notifications, shared));
                var job = job(app, shared);
                var sharedProof = (NotificationAttachmentStorageProof) sharedRead.get().systemProof();
                assertThat(sharedProof.ownerTenantId()).isEqualTo(user.tenantId());
                assertThat(sharedRead.get().identity().ownerTenantId()).isEqualTo(user.tenantId());
                assertThat(sharedProof.reference()).isEqualTo("notification-delivery:" + shared.id() + ":job:" + job + ":attempt:1");
                assertDispatch(jdbc, storage.id(), sharedProof, SECOND_TENANT);
                assertThat(smtp.connections()).isEqualTo(2);

                var worker = app.getBean(AsyncJobWorker.class);
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                        assertThat(worker.findById(job).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED));
                assertThat(worker.runById(job)).isFalse();
                assertThat(smtp.connections()).isEqualTo(2);
                assertThat(phases(jdbc, sharedProof.reference())).containsExactly("ADMITTED", "DISPATCH_ADMITTED");
            }
        }
    }

    private static void rejectInvalidUses(ConfigurableApplicationContext app, SecurityContext user, FileStorageOperation operation) {
        var proof = (NotificationAttachmentStorageProof) operation.systemProof();
        var access = proof.delivery();
        var attempt = access.attempt();
        var files = app.getBean(FileApplicationService.class);
        var attachments = app.getBean(EmailAttachmentFilePort.class);
        var jdbc = app.getBean(JdbcTemplate.class);
        var expected = proof.binding();

        for (var invalid : List.of(
                new EmailAttachmentAccess.Delivery(access.sourceAppId(), access.tenantId(), access.deliveryId()),
                new EmailAttachmentAccess.Delivery(SECOND_APP, access.tenantId(), access.deliveryId(), attempt),
                new EmailAttachmentAccess.Delivery(access.sourceAppId(), access.tenantId(), access.deliveryId(),
                        new EmailAttachmentAccess.Delivery.Attempt(
                                new NotificationProviderExecution.JobAttempt(attempt.job().jobId(), attempt.job().physicalAttempt() + 1),
                                attempt.deliveryVersion(), attempt.deadline())),
                new EmailAttachmentAccess.Delivery(access.sourceAppId(), access.tenantId(), access.deliveryId(),
                        new EmailAttachmentAccess.Delivery.Attempt(attempt.job(), attempt.deliveryVersion() + 1, attempt.deadline())),
                new EmailAttachmentAccess.Delivery(access.sourceAppId(), access.tenantId(), access.deliveryId(),
                        new EmailAttachmentAccess.Delivery.Attempt(attempt.job(), attempt.deliveryVersion(), Instant.EPOCH)))) {
            assertThatThrownBy(() -> attachments.read(invalid, proof.fileCode(), expected.bizType(), expected.bizId(), expected.bizRole(), TEXT))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertThat(phases(jdbc, invalid.executionReference())).isEmpty();
        }
        assertThatThrownBy(() -> attachments.read(access, proof.fileCode(), expected.bizType(), expected.bizId(), "UNSELECTED", TEXT))
                .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        var exact = new ReadInternalFileContentCommand(user.tenantId(), proof.fileCode(),
                FileModuleEmailAttachmentAdapter.PURPOSE, TEXT, expected);
        assertThatThrownBy(() -> files.readInternalContent(exact, new InternalFileExecutionContext(user.appContext(), proof.reference())))
                .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        var context = new InternalFileExecutionContext(user.appContext(), proof.reference(), proof);
        assertThatThrownBy(() -> files.readInternalContent(new ReadInternalFileContentCommand(
                user.tenantId(), proof.fileCode(), "wrong-purpose", TEXT, expected), context))
                .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        assertThatThrownBy(() -> files.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(
                user.tenantId(), proof.fileCode(), FileModuleEmailAttachmentAdapter.PURPOSE, TEXT, expected), context))
                .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        assertThat(phases(jdbc, proof.reference())).isEmpty();
    }

    private static void revokeBindingAfterInitialAdmission(ConfigurableApplicationContext app, FileStorageOperation operation) {
        var boundary = app.getBean(ManagedStorageApplicationPostgresTest.FixtureCredentialTransactions.class);
        boundary.afterRequired.set(() -> {
            var binding = operation.validatedBinding();
            var files = app.getBean(FileRepository.class);
            new TransactionTemplate(app.getBean(PlatformTransactionManager.class)).executeWithoutResult(tx -> {
                files.lockActiveRole(binding.tenantId(), binding.sourceAppId(), binding.bizType(), binding.bizId(), binding.bizRole());
                files.saveBinding(binding.unbind(FileActorType.SYSTEM, null, "notification-revoke-fixture", Instant.now()));
            });
        });
    }

    private static void installScope(JdbcTemplate jdbc, long app, long tenant) throws SQLException {
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), app, tenant);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(?,?,?,'ACTIVE',now(),now(),now())
                """, MybatisPlusIdGenerator.nextId(), tenant, app);
    }

    private static Long job(ConfigurableApplicationContext app, MessageDelivery delivery) {
        return app.getBean(JdbcTemplate.class).queryForObject(
                "select job_id from async_job where job_type='notification.send-delivery' and biz_id=?",
                Long.class, delivery.id().toString());
    }

    private static MessageDelivery complete(ConfigurableApplicationContext app, NotificationRepository notifications, MessageDelivery delivery) {
        Long jobId = job(app, delivery);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> {
            app.getBean(AsyncJobWorker.class).runById(jobId);
            var status = notifications.findDeliveryById(delivery.tenantId(), delivery.id()).orElseThrow().status();
            return status != MessageDeliveryStatus.PENDING && status != MessageDeliveryStatus.SENDING;
        });
        return notifications.findDeliveryById(delivery.tenantId(), delivery.id()).orElseThrow();
    }

    private static void assertSent(ControlledSmtpServer smtp, MessageDelivery saved) throws Exception {
        assertThat(saved.status()).as("provider result %s", saved.providerErrorCode()).isEqualTo(MessageDeliveryStatus.SENT);
        byte[] wire = smtp.awaitMessage(Duration.ofSeconds(2));
        assertThat(wire).isNotNull();
        var mime = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(wire));
        assertThat(hasAttachment((Multipart) mime.getContent())).isTrue();
    }

    private static void assertDispatch(JdbcTemplate jdbc, Long credentialId, NotificationAttachmentStorageProof proof, Long tenantId) {
        assertThat(jdbc.queryForList("""
                select actor_type, actor_id, source_app_id, execution_tenant_id
                from credential_use_log where credential_id=? and admission_phase='DISPATCH_ADMITTED'
                and execution_reference=?
                """, credentialId, proof.reference())).singleElement().satisfies(row -> assertThat(row)
                        .containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null)
                        .containsEntry("source_app_id", proof.delivery().sourceAppId()).containsEntry("execution_tenant_id", tenantId));
    }

    private static List<String> phases(JdbcTemplate jdbc, String reference) {
        return jdbc.queryForList("select admission_phase from credential_use_log where execution_reference=? order by id",
                String.class, reference);
    }

    private static SecurityContext session(ConfigurableApplicationContext app) {
        Long admin = app.getBean(JdbcTemplate.class).queryForObject("select id from sys_user where username='admin'", Long.class);
        var user = app.getBean(IamAuthenticationService.class).createSecurityContext(admin, 1L,
                app.getBean(AppContextResolver.class).requireAppContext(1L));
        var session = app.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(user,
                RefreshClientType.ADMIN_WEB, "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return user.withSessionId(session.sessionId());
    }

    private static MessageDelivery schedule(ConfigurableApplicationContext app, SecurityContext user, SecurityContext runtime,
            NotificationRepository notifications, boolean staticFile) {
        var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var bizId = "notification-" + MybatisPlusIdGenerator.nextId();
        var checksum = Sha256Digests.bytes(CONTENT);
        var templateId = MybatisPlusIdGenerator.nextId();
        var bindingType = staticFile ? "message_template" : "TEST";
        var bindingId = staticFile ? templateId.toString() : bizId;
        var bindingRole = staticFile ? "email_attachment" : "CONTENT";
        var file = app.getBean(FileApplicationService.class).directUpload(new DirectFileUploadCommand(user, "owned.txt", "text/plain",
                (long) CONTENT.length, checksum, "TEST", bindingType, bindingId, bindingRole, FileVisibility.INTERNAL,
                FileSensitivityLevel.NORMAL, bizId, new ByteArrayInputStream(CONTENT)));
        var request = MessageRequest.create(MybatisPlusIdGenerator.nextId(), runtime.tenantId(), runtime.appId(), MessageRequestSource.MANUAL,
                null, null, null, MessageType.OPERATIONS, "TEST", bizId, bizId, "{}", null,
                "notification-storage-fixture", runtime.actor().actorType().name(), runtime.actor().actorId(), runtime.executionReference(), now);
        String config = staticFile
                ? """
                    {"email":{"attachments":[{"source":"STATIC_FILE","fileCode":"%s","required":true}]}}
                    """.formatted(file.fileCode()) : "{}";
        var draft = MessageTemplate.draft(templateId, user.appId(), staticFile ? null : user.tenantId(),
                "fixture-" + bizId, "Owned attachment", List.of(MessageChannel.EMAIL), MessageType.OPERATIONS,
                MessageContentFormat.PLAIN_TEXT, "zh-CN", 1, "Owned attachment", "Notification content",
                null, "{}", config, user.actor().actorId(), now);
        var template = draft.publish(user.actor().actorId(), now);
        var payload = new EmailChannelPayloadCodec().encode(new EmailChannelPayloadSnapshot(1, EmailContentType.TEXT,
                EmailSignatureMode.NONE, null, List.of(new EmailAttachmentSnapshot(staticFile ? "STATIC_FILE" : "CONTEXT_FILE",
                        file.fileCode(), "owned.txt", "text/plain", (long) CONTENT.length, checksum, true, bindingType, bindingId,
                        bindingRole, "RESOLVED", null))));
        var delivery = MessageDelivery.pending(MybatisPlusIdGenerator.nextId(), runtime.tenantId(), request.id(), MessageChannel.EMAIL,
                template.id(), template.templateCode(), template.version(), RecipientType.EMAIL_ADDRESS, "test@example.com", "test-address", "t***@example.com", true,
                "Owned attachment", "Notification content", payload, null, 0, now);
        new TransactionTemplate(app.getBean(PlatformTransactionManager.class)).executeWithoutResult(tx -> {
            if (!staticFile) {
                var repository = app.getBean(FileRepository.class);
                repository.saveBinding(new FileBinding(MybatisPlusIdGenerator.nextId(), user.tenantId(), SECOND_APP,
                        file.fileId(), bindingType, bindingId, bindingRole, FileVisibility.INTERNAL, 0, FileActorType.SYSTEM,
                        null, now, null, "notification-other-app-fixture", null, null, null));
                repository.saveBinding(new FileBinding(MybatisPlusIdGenerator.nextId(), user.tenantId(), user.appId(),
                        file.fileId(), bindingType, bindingId, "UNSELECTED", FileVisibility.INTERNAL, 0, FileActorType.SYSTEM,
                        null, now, null, "notification-unselected-role-fixture", null, null, null));
            }
            notifications.saveTemplate(draft);
            notifications.saveTemplate(template);
            notifications.saveRequestIfAbsent(request);
            notifications.saveDelivery(delivery);
            app.getBean(ManagedSmtpCredentials.class).freezeProvider(runtime.appId(), runtime.tenantId(), delivery.id());
            app.getBean(MessageDeliveryDispatchPort.class).schedule(runtime, delivery);
        });
        return delivery;
    }

    private static boolean hasAttachment(Multipart parts) throws Exception {
        for (int index = 0; index < parts.getCount(); index++) {
            var part = parts.getBodyPart(index);
            if ("owned.txt".equals(part.getFileName()) && java.util.Arrays.equals(part.getInputStream().readAllBytes(), CONTENT)) {
                return true;
            }
            if (part.getContent() instanceof Multipart nested && hasAttachment(nested)) return true;
        }
        return false;
    }

    record StorageFixture(Target target) { }

    /** Counts independent native client connections and preserves the exact signed HTTP bytes to MinIO. */
    static final class CountingStoragePeer implements AutoCloseable {
        private final ServerSocket listener = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
        private final Set<Socket> active = ConcurrentHashMap.newKeySet();
        private final AtomicInteger connections = new AtomicInteger();

        CountingStoragePeer(URI target) throws IOException {
            workers.execute(() -> {
                while (!listener.isClosed()) {
                    try {
                        var client = listener.accept();
                        active.add(client);
                        connections.incrementAndGet();
                        workers.execute(() -> bridge(client, target));
                    } catch (IOException closed) {
                        if (!listener.isClosed()) throw new java.io.UncheckedIOException(closed);
                    }
                }
            });
        }

        String endpoint() { return "http://127.0.0.1:" + listener.getLocalPort(); }
        int connections() { return connections.get(); }

        private void bridge(Socket client, URI target) {
            try (client; var upstream = new Socket(target.getHost(), target.getPort())) {
                workers.execute(() -> relay(client, upstream));
                relay(upstream, client);
            } catch (IOException closed) {
                if (!listener.isClosed()) throw new java.io.UncheckedIOException(closed);
            } finally {
                active.remove(client);
            }
        }

        private static void relay(Socket from, Socket to) {
            try {
                from.getInputStream().transferTo(to.getOutputStream());
                to.shutdownOutput();
            } catch (IOException closed) {
                // Either peer can close its socket when the scoped native handle drains.
            }
        }

        @Override public void close() throws IOException {
            listener.close();
            for (var client : active) client.close();
            workers.shutdownNow();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixtureConfiguration {
        @Bean
        ThreadPoolTaskScheduler notificationStorageScheduler() {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.setRemoveOnCancelPolicy(true);
            return scheduler;
        }

        @Bean
        ManagedStorageApplicationPostgresTest.FixtureCredentialTransactions notificationCredentialTransactions(PlatformTransactionManager manager) {
            return new ManagedStorageApplicationPostgresTest.FixtureCredentialTransactions(manager);
        }

        @Bean
        AutoCloseableManagedStorage notificationStorage(ManagedStorageCredentials credentials,
                @Qualifier("notificationStorageScheduler") ThreadPoolTaskScheduler scheduler) {
            return new AutoCloseableManagedStorage(spy(credentials.createObjectStorage(scheduler)));
        }

        @Bean
        FileApplicationService fileApplicationService(FileRepository files, StorageWriteLifecycle writes,
                AutoCloseableManagedStorage nativeStorage, StorageFixture fixture, PlatformTransactionManager transactions,
                FileCodeGenerator codes, FileProperties properties, Clock clock, List<FileMutationGuard> guards) {
            var storage = nativeStorage.storage();
            var admission = new StorageTargetAdmission() {
                @Override public Target currentTarget(Execution execution) { return fixture.target(); }
                @Override public void requireReservation(Execution execution, Target target) {
                    assertThat(target).isEqualTo(fixture.target());
                }
            };
            var owner = new FileStorageOwner(writes, files, storage, admission, MybatisPlusIdGenerator::nextId, transactions);
            return new FileApplicationService(files, storage, MybatisPlusIdGenerator::nextId, codes, clock, properties, guards, owner);
        }
    }

    record AutoCloseableManagedStorage(ManagedObjectStoragePort storage) implements AutoCloseable {
        @Override public void close() throws Exception { storage.close(); }
    }
}
