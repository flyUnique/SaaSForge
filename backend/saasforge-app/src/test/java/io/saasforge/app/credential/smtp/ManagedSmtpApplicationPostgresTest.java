package io.saasforge.app.credential.smtp;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.notification.adapter.channel.email.SmtpEmailMessageChannelPort;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.application.DispatchMessageDeliveryCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationDeliveryRecoveryService;
import io.saasforge.notification.domain.NotificationDeliveryRecoveryReference;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.ControlledSmtpServer;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.bootstrap.admin.enabled=true", "saasforge.bootstrap.admin.execution-id=managed-smtp-fixture",
                "saasforge.notification.email.enabled=true", "saasforge.notification.email.owner-scope=APP",
                "saasforge.notification.email.owner-app-id=1", "saasforge.notification.email.host=127.0.0.1",
                "saasforge.notification.email.connection-id=1",
                "saasforge.notification.email.ssl-enabled=false", "saasforge.notification.email.provider-code=fixture-smtp",
                "saasforge.verification.code-secret=synthetic-test-verification-code-secret"})
class ManagedSmtpApplicationPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final ControlledSmtpServer SMTP = receiver();

    @Autowired JdbcTemplate jdbc;
    @Autowired CredentialAdoptionReadiness readiness;
    @Autowired IamAuthenticationService authentication;
    @Autowired RefreshSessionService sessions;
    @Autowired AppContextResolver apps;
    @Autowired CredentialManagementService credentials;
    @Autowired ManagedSmtpCredentials smtpCredentials;
    @Autowired @Qualifier("smtpEmailMessageChannelPort") SmtpEmailMessageChannelPort channel;
    @Autowired NotificationApplicationService application;
    @Autowired NotificationDeliveryRecoveryService recovery;
    @Autowired NotificationRepository notifications;
    @Autowired NotificationSecretCodec secretCodec;
    @Autowired NotificationSendJobHandler handler;
    @Autowired AsyncJobRepository jobs;
    @Autowired TransactionTemplate transactions;
    @Autowired Clock clock;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> "Synthetic-" + java.util.UUID.randomUUID());
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
        registry.add("saasforge.notification.email.port", SMTP::port);
    }

    @AfterAll
    static void closeSmtp() throws IOException { SMTP.close(); }

    @Test
    void exactOwnerAndTargetAreRequiredBeforeAuthAndOneLostReceiptCannotReplay() throws Exception {
        assertThat(readiness.status(SmtpCredentialCutover.BATCH, SmtpCredentialCutover.STAGE, false))
                .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
        assertThat(channel.isCredentialReady()).isFalse();
        var operator = session();
        var selection = smtpCredentials.selection(operator);
        assertThat(selection.canSelect()).isTrue();
        var scope = CredentialScope.app(1L);
        var material = credentials.create(operator, new CreateCredentialCommand(scope, "fixture-smtp", "SMTP fixture",
                new CredentialMaterial.UsernamePassword(ControlledSmtpServer.USERNAME, ControlledSmtpServer.PASSWORD), null));
        assertThat(smtpCredentials.select(operator, selection.connectionId(), selection.connectionRevision(), material.id()).credentialId())
                .isEqualTo(material.id());
        assertThat(channel.isCredentialReady()).isTrue();
        Long bindingId = jdbc.queryForObject("select binding_id from notification_smtp_credential_binding", Long.class);
        assertThatThrownBy(() -> smtpCredentials.retire(operator, io.saasforge.metadata.MetadataScope.APP, bindingId, 0))
                .hasMessage("SMTP_REVISION_STILL_CONFIGURED");

        // Same real tenant and another active App, with no right to this APP-owned SMTP server.
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 804, 1);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(840,1,804,'ACTIVE',now(),now(),now())
                """);
        var crossApp = delivery(804L, null);
        handler.handle(job(804L, crossApp.id()));
        assertThat(current(crossApp).providerErrorCode()).isEqualTo("EMAIL_SMTP_CREDENTIAL_UNAVAILABLE");

        // A slot with the same reference and a different policy digest cannot establish this target.
        String digest = jdbc.queryForObject("select policy_digest from notification_smtp_credential_binding", String.class);
        jdbc.update("update notification_smtp_credential_binding set policy_digest=repeat('e',64)");
        var wrongTarget = delivery(1L, null);
        handler.handle(job(1L, wrongTarget.id()));
        assertThat(current(wrongTarget).providerErrorCode()).isEqualTo("EMAIL_SMTP_CREDENTIAL_UNAVAILABLE");
        assertThat(SMTP.connections()).isZero();
        jdbc.update("update notification_smtp_credential_binding set policy_digest=?", digest);

        var delivery = delivery(1L, null);
        handler.handle(job(1L, delivery.id()));
        assertThat(current(delivery).status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(current(delivery).providerMessageId()).isEqualTo("saasforge-email-" + delivery.id());
        assertThat(SMTP.awaitMessage(Duration.ofSeconds(5))).isNotNull();
        assertThat(SMTP.authenticated()).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                select count(*) from credential_use_log where credential_id=? and execution_scope='APP'
                    and source_app_id=1 and execution_tenant_id=1 and actor_type='SYSTEM' and actor_id is null
                """, Long.class, material.id())).isPositive();

        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 1, 805);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(841,805,1,'ACTIVE',now(),now(),now())
                """);
        var protectedDelivery = delivery(1L, null, 805L, true);
        handler.handle(job(1L, 805L, protectedDelivery.id()));
        assertThat(current(protectedDelivery).status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(NotificationSecretCodec.isErased(current(protectedDelivery).channelPayloadSnapshot())).isTrue();
        var protectedWire = SMTP.awaitMessage(Duration.ofSeconds(5));
        assertThat(protectedWire).isNotNull();
        assertThat(new String(protectedWire, java.nio.charset.StandardCharsets.US_ASCII)).contains("Synthetic challenge");
        assertThat(jdbc.queryForObject("""
                select count(*) from credential_use_log where credential_id=? and source_app_id=1 and execution_tenant_id=805
                """, Long.class, material.id())).isPositive();

        var manual = delivery(1L, null);
        assertThat(application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, manual.id())).status())
                .isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(SMTP.awaitMessage(Duration.ofSeconds(5))).isNotNull();

        var template = application.createTemplate(new io.saasforge.notification.application.CreateMessageTemplateCommand(
                operator, io.saasforge.metadata.MetadataScope.TENANT, "smtp-live-fixture", "SMTP live fixture",
                io.saasforge.notification.domain.MessageChannel.EMAIL, io.saasforge.notification.domain.MessageType.OPERATIONS,
                "zh-CN", 1, "Original template subject", "Original template body", null, "{}", "{}"));
        var live = application.testTemplate(new io.saasforge.notification.application.TestMessageTemplateCommand(
                operator, io.saasforge.metadata.MetadataScope.TENANT, template.id(), Map.of(), true,
                io.saasforge.notification.domain.MessageChannel.EMAIL,
                new io.saasforge.notification.application.TestMessageRecipient(null, "recipient@example.com", null), null));
        assertThat(live.success()).isTrue();
        assertThat(SMTP.awaitMessage(Duration.ofSeconds(5))).isNotNull();

        SMTP.loseReceipt(true);
        var unknown = delivery(1L, null);
        var job = job(1L, unknown.id());
        handler.handle(job);
        assertThat(SMTP.awaitMessage(Duration.ofSeconds(5))).isNotNull();
        assertThat(current(unknown).status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        int afterUnknown = SMTP.connections();
        handler.handle(job);
        application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, unknown.id()));
        assertThat(SMTP.connections()).isEqualTo(afterUnknown);

        SMTP.loseReceipt(false);
        var cancelledDelivery = delivery(1L, null);
        var cancelledJob = job(1L, cancelledDelivery.id());
        SMTP.afterAuth(() -> cancelFixtureJob(cancelledJob));
        handler.handle(cancelledJob);
        SMTP.afterAuth(() -> { });
        assertThat(current(cancelledDelivery).status()).isEqualTo(MessageDeliveryStatus.FAILED);
        assertThat(SMTP.awaitMessage(Duration.ofMillis(200))).isNull();
        assertThat(SMTP.connections()).isEqualTo(afterUnknown + 1);

        var stoppedDuringEhlo = delivery(1L, null);
        var stoppedDuringEhloJob = job(1L, stoppedDuringEhlo.id());
        int authBeforeEhlo = SMTP.authAttempts();
        SMTP.beforeEhloReply(() -> cancelFixtureJob(stoppedDuringEhloJob));
        handler.handle(stoppedDuringEhloJob);
        SMTP.beforeEhloReply(() -> { });
        assertThat(SMTP.authAttempts()).isEqualTo(authBeforeEhlo);
        assertThat(SMTP.awaitMessage(Duration.ofMillis(200))).isNull();

        SMTP.loginEnabled(true);
        var healthyLogin = delivery(1L, null);
        handler.handle(job(1L, healthyLogin.id()));
        assertThat(current(healthyLogin).status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(SMTP.awaitMessage(Duration.ofSeconds(5))).isNotNull();
        assertThat(SMTP.loginUsernames()).isEqualTo(1);
        assertThat(SMTP.loginPasswords()).isEqualTo(1);

        var stoppedDuringPasswordChallenge = delivery(1L, null);
        var passwordJob = job(1L, stoppedDuringPasswordChallenge.id());
        SMTP.beforePasswordChallenge(() -> cancelFixtureJob(passwordJob));
        handler.handle(passwordJob);
        SMTP.beforePasswordChallenge(() -> { });
        int usernamesAfterCancellation = SMTP.loginUsernames();
        int passwordsAfterCancellation = SMTP.loginPasswords();
        byte[] dataAfterCancellation = SMTP.awaitMessage(Duration.ofMillis(200));

        int connectionsBeforeRevocation = SMTP.connections();
        SMTP.beforeUsernameChallenge(() -> credentials.changeStatus(operator, scope, material.id(), material.versionNo(), CredentialStatus.DISABLED));
        var revokedDuringUsernameChallenge = delivery(1L, null);
        handler.handle(job(1L, revokedDuringUsernameChallenge.id()));
        byte[] dataAfterRevocation = SMTP.awaitMessage(Duration.ofMillis(200));
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(current(stoppedDuringPasswordChallenge).providerErrorCode()).isEqualTo("EMAIL_SMTP_CREDENTIAL_UNAVAILABLE"),
                () -> assertThat(usernamesAfterCancellation).as("LOGIN username reached the server before the second challenge").isEqualTo(2),
                () -> assertThat(passwordsAfterCancellation).as("cancelled Job must not disclose the LOGIN password").isEqualTo(1),
                () -> assertThat(dataAfterCancellation).isNull(),
                () -> assertThat(current(revokedDuringUsernameChallenge).providerErrorCode()).isEqualTo("EMAIL_SMTP_CREDENTIAL_UNAVAILABLE"),
                () -> assertThat(SMTP.loginUsernames()).as("revoked material must not disclose the LOGIN username").isEqualTo(2),
                () -> assertThat(SMTP.loginPasswords()).isEqualTo(1),
                () -> assertThat(dataAfterRevocation).isNull());
        assertThat(SMTP.connections()).isEqualTo(connectionsBeforeRevocation + 1);
        var disabled = delivery(1L, null);
        handler.handle(job(1L, disabled.id()));
        assertThat(current(disabled).providerErrorCode()).isEqualTo("EMAIL_SMTP_CREDENTIAL_UNAVAILABLE");
        assertThat(SMTP.connections()).isEqualTo(connectionsBeforeRevocation + 1);
        assertThat(channel.isCredentialReady()).isFalse();
    }

    @Test
    void expiredProtectedDeliveryWithDataFenceRecoversUnknownBeforeOpeningItsBody() {
        var delivery = delivery(1L, null, 1L, true);
        String expired = secretCodec.seal(1L, 1L, delivery.id(), clock.instant().minusSeconds(1),
                "{\"subject\":\"Synthetic\",\"body\":\"Synthetic challenge\",\"payload\":\"{}\"}");
        jdbc.update("""
                update message_delivery set status='SENDING', version_no=1, updated_at=now()-interval '2 minutes',
                    smtp_data_version=1, smtp_data_reference='async-job:123:attempt:1', smtp_data_at=now()-interval '2 minutes',
                    channel_payload_snapshot=cast(? as jsonb) where id=?
                """, expired, delivery.id());
        int connections = SMTP.connections();
        var recovered = application.dispatchDelivery(new DispatchMessageDeliveryCommand(session(), delivery.id()));
        assertThat(recovered.status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        assertThat(recovered.attempts()).isEqualTo(delivery.attempts());
        assertThat(NotificationSecretCodec.isErased(current(delivery).channelPayloadSnapshot())).isTrue();
        assertThat(SMTP.connections()).isEqualTo(connections);
    }

    @Test
    void stoppedJobRecoversThePersistedFenceWhenSmtpProviderIsAbsent() {
        var delivery = delivery(1L, null);
        var job = job(1L, delivery.id());
        long runningVersion = job.versionNo();
        job.requestCancellation(clock.instant());
        job.markCancelledAtSafePoint(clock.instant());
        assertThat(jobs.updateIfVersionMatches(job, runningVersion)).isTrue();
        jdbc.update("""
                update message_delivery set status='SENDING', version_no=1, smtp_data_version=1,
                    smtp_data_reference=?, smtp_data_at=now() where id=?
                """, "async-job:" + job.jobId() + ":attempt:1", delivery.id());
        int connections = SMTP.connections();
        NotificationApplicationService target = AopTestUtils.getUltimateTargetObject(application);
        Object configuredProviders = ReflectionTestUtils.getField(target, "channelPorts");
        try {
            ReflectionTestUtils.setField(target, "channelPorts", Map.of());
            recovery.reconcile(new NotificationDeliveryRecoveryReference(1L, 1L, delivery.id()));
        } finally {
            ReflectionTestUtils.setField(target, "channelPorts", configuredProviders);
        }
        assertThat(current(delivery).status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        assertThat(SMTP.connections()).isEqualTo(connections);
    }

    private void cancelFixtureJob(AsyncJob job) {
        long runningVersion = job.versionNo();
        job.requestCancellation(clock.instant());
        if (!jobs.updateIfVersionMatches(job, runningVersion)) throw new IllegalStateException("fixture cancellation failed");
    }

    private SecurityContext session() {
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(admin, 1L, apps.requireAppContext(1L));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private MessageDelivery delivery(Long appId, Long accountId) {
        return delivery(appId, accountId, 1L, false);
    }

    private MessageDelivery delivery(Long appId, Long accountId, Long tenantId, boolean protectedBody) {
        var now = clock.instant();
        var request = io.saasforge.notification.domain.MessageRequest.create(
                MybatisPlusIdGenerator.nextId(), tenantId, appId, io.saasforge.notification.domain.MessageRequestSource.MANUAL,
                null, null, null, io.saasforge.notification.domain.MessageType.OPERATIONS, "smtp-fixture",
                "fixture", "smtp-fixture:" + MybatisPlusIdGenerator.nextId(), "{}", null, "smtp-fixture", "SYSTEM", null,
                "fixture:smtp", now);
        Long deliveryId = MybatisPlusIdGenerator.nextId();
        String content = protectedBody ? secretCodec.seal(tenantId, appId, deliveryId, now.plusSeconds(30),
                "{\"subject\":\"Verification fixture\",\"body\":\"Synthetic challenge\",\"payload\":\"{}\"}") : "{}";
        var delivery = MessageDelivery.pending(deliveryId, tenantId, request.id(),
                io.saasforge.notification.domain.MessageChannel.EMAIL, 100L, "smtp-fixture", 1,
                io.saasforge.notification.domain.MessageContentFormat.HTML,
                io.saasforge.notification.domain.RecipientType.EMAIL_ADDRESS, "recipient@example.com", null,
                "r***@example.com", true, protectedBody ? null : "Original subject",
                protectedBody ? "[REDACTED]" : "<p>Original rendered message</p>", content, accountId, 0, now);
        transactions.executeWithoutResult(status -> {
            notifications.saveRequestIfAbsent(request);
            notifications.saveDelivery(delivery);
            smtpCredentials.freezeProvider(appId, tenantId, delivery.id());
        });
        return delivery;
    }

    private AsyncJob job(Long appId, Long deliveryId) {
        return job(appId, 1L, deliveryId);
    }

    private AsyncJob job(Long appId, Long tenantId, Long deliveryId) {
        Long jobId = MybatisPlusIdGenerator.nextId();
        var job = AsyncJob.create(tenantId, appId, jobId, NotificationSendJobHandler.JOB_TYPE, "message_delivery",
                deliveryId.toString(), Map.of("deliveryId", deliveryId.toString()), 2, "notification:delivery:" + deliveryId,
                AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(2), "smtp-fixture", clock.instant());
        return transactions.execute(status -> {
            jobs.insert(job);
            return jobs.claimById(jobId, clock.instant()).orElseThrow();
        });
    }

    private MessageDelivery current(MessageDelivery delivery) {
        return notifications.findDeliveryById(delivery.tenantId(), delivery.id()).orElseThrow();
    }

    private static ControlledSmtpServer receiver() {
        try {
            return new ControlledSmtpServer();
        } catch (IOException invalid) {
            throw new IllegalStateException(invalid);
        }
    }
}
