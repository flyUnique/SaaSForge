package io.saasforge.app.credential.wrappedsms;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.SmsSenderContext;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsRequest;
import io.saasforge.notification.application.CreateMessageEventRuleCommand;
import io.saasforge.notification.application.PublishMessageTemplateCommand;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.port.NotificationExecutionContextPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmsProviderSendMode;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsGateway;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsProperties;
import io.saasforge.notification.adapter.channel.sms.aliyun.HttpAliyunWrappedSmsGateway;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.application.DispatchMessageDeliveryCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationPurpose;
import io.saasforge.verification.domain.VerificationSubjectType;
import io.saasforge.verification.port.VerificationRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = {SaaSForgeApplication.class, ManagedWrappedSmsApplicationPostgresTest.ControlledNetwork.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.bootstrap.admin.enabled=true", "saasforge.bootstrap.admin.execution-id=managed-wrapped-sms-fixture",
                "saasforge.notification.sms.aliyun-wrapper.enabled=true", "saasforge.notification.sms.aliyun-wrapper.owner-scope=APP",
                "saasforge.notification.sms.aliyun-wrapper.owner-app-id=1", "saasforge.notification.sms.aliyun-wrapper.global-enabled=true",
                "saasforge.notification.sms.aliyun-wrapper.global-from=Fixture",
                "saasforge.notification.sms.aliyun-wrapper.global-region=ap-southeast-5",
                "saasforge.notification.sms.aliyun-wrapper.global-endpoint-override=dysmsapi.ap-southeast-5.aliyuncs.com",
                "saasforge.verification.code-secret=synthetic-test-verification-code-secret"})
class ManagedWrappedSmsApplicationPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final String DOMESTIC_TOKEN = "synthetic-wrapped-domestic-key";
    private static final String GLOBAL_TOKEN = "synthetic-wrapped-global-key";
    private static final String MESSAGE = "Synthetic verification body 724193.";
    private static final String HASH = "a".repeat(64);
    private static final ControlledWrappedSmsReceiver RECEIVER = receiver();
    private static final AtomicReference<Runnable> BEFORE_WIRE = new AtomicReference<>(() -> { });

    @LocalServerPort int port;
    @Autowired AuthTokenService tokens;
    @Autowired AliyunWrappedSmsGateway gateway;
    @Autowired NotificationExecutionContextPort executionContexts;
    @Autowired JdbcTemplate jdbc;
    @Autowired CredentialAdoptionReadiness readiness;
    @Autowired IamAuthenticationService authentication;
    @Autowired RefreshSessionService sessions;
    @Autowired AppContextResolver apps;
    @Autowired CredentialManagementService credentials;
    @Autowired ManagedWrappedSmsCredentials wrapped;
    @Autowired NotificationApplicationService application;
    @Autowired NotificationRepository notifications;
    @Autowired VerificationRepository verification;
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
        registry.add("saasforge.notification.sms.aliyun-wrapper.endpoint", () -> RECEIVER.uri("/sms/sendSyncSms?site=one").toString());
        registry.add("saasforge.notification.sms.aliyun-wrapper.global-endpoint", () -> RECEIVER.uri("/sms/sendBatchMessageToGlobe").toString());
    }

    @AfterAll
    static void closeReceiver() throws Exception { RECEIVER.close(); }

    @Test
    void exactRouteAndOwnedAttemptGateTheSocketAndLostRepliesNeverReplay() throws Exception {
        assertThat(readiness.status(WrappedSmsCredentialCutover.BATCH, WrappedSmsCredentialCutover.STAGE, false))
                .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
        var operator = session();
        var appScope = CredentialScope.app(1L);
        var domestic = credentials.create(operator, new CreateCredentialCommand(appScope, "fixture-domestic", "Domestic fixture",
                new CredentialMaterial.ApiKey(DOMESTIC_TOKEN), null));
        var global = credentials.create(operator, new CreateCredentialCommand(CredentialScope.global(), "fixture-global", "Global fixture",
                new CredentialMaterial.ApiKey(GLOBAL_TOKEN), null));
        for (var selection : wrapped.selections(operator)) {
            Long id = selection.route().equals("ALIYUN_DOMESTIC") ? domestic.id() : global.id();
            assertThat(wrapped.select(operator, selection.providerId(), selection.policyRevision(), id).credentialId()).isEqualTo(id);
        }
        assertThat(wrapped.selections(operator)).hasSize(2);

        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 804, 1);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(840,1,804,'ACTIVE',now(),now(),now())
                """);
        var crossApp = delivery(804L, "ALIYUN_DOMESTIC", "+8615850570616");
        handler.handle(job(804L, crossApp.id()));
        assertThat(current(crossApp).providerErrorCode()).isEqualTo("NOTIFICATION_PROVIDER_REJECTED");

        String originalDigest = jdbc.queryForObject("""
                select policy_digest from notification_wrapped_sms_credential_binding where owner_scope='APP'
                """, String.class);
        jdbc.update("update notification_wrapped_sms_credential_binding set policy_digest=repeat('e',64) where owner_scope='APP'");
        var wrongTarget = delivery(1L, "ALIYUN_DOMESTIC", "+8615850570616");
        handler.handle(job(1L, wrongTarget.id()));
        assertThat(current(wrongTarget).providerErrorCode()).isEqualTo("NOTIFICATION_PROVIDER_REJECTED");
        jdbc.update("update notification_wrapped_sms_credential_binding set policy_digest=? where owner_scope='APP'", originalDigest);
        var staleAttempt = delivery(1L, "ALIYUN_DOMESTIC", "+8615850570616");
        var oldAttempt = job(1L, staleAttempt.id());
        jdbc.update("update async_job set attempts=2 where job_id=?", oldAttempt.jobId());
        handler.handle(oldAttempt);
        assertThat(current(staleAttempt).providerErrorCode()).isEqualTo("NOTIFICATION_PROVIDER_REJECTED");

        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 1, 805);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(841,805,1,'ACTIVE',now(),now(),now())
                """);
        var otherTenantJob = job(1L, 805L, staleAttempt.id());
        assertThat(handler.handle(otherTenantJob).succeeded()).isFalse();
        assertThat(RECEIVER.connections()).isZero();

        var appLog = (Logger) LoggerFactory.getLogger(NotificationApplicationService.class);
        var log = new ListAppender<ILoggingEvent>();
        log.start();
        appLog.addAppender(log);
        try {
            var protectedDelivery = delivery(1L, "ALIYUN_DOMESTIC", "+8615850570616");
            var job = job(1L, protectedDelivery.id());
            assertThat(handler.handle(job).succeeded()).isTrue();
            assertThat(current(protectedDelivery).status()).isEqualTo(MessageDeliveryStatus.SENT);
            assertThat(NotificationSecretCodec.isErased(current(protectedDelivery).channelPayloadSnapshot())).isTrue();
            var domesticWire = RECEIVER.next();
            assertThat(domesticWire.path()).isEqualTo("/sms/sendSyncSms?site=one");
            assertThat(domesticWire.payload().path("apiCode").asString()).isEqualTo("959");
            assertThat(domesticWire.payload().path("phoneNumbers").asString()).isEqualTo("15850570616");
            assertThat(domesticWire.payload().path("message").asString()).isEqualTo(MESSAGE);
            assertThat(domesticWire.payload().path("token").asString()).isEqualTo(DOMESTIC_TOKEN);
            assertThat(domesticWire.authorization()).isFalse();
            assertThat(jdbc.queryForObject("select to_jsonb(j)::text from async_job j where j.job_id=?", String.class, job.jobId()))
                    .doesNotContain(DOMESTIC_TOKEN, GLOBAL_TOKEN, MESSAGE);
            assertThat(jdbc.queryForObject("select to_jsonb(d)::text from message_delivery d where d.id=?", String.class, protectedDelivery.id()))
                    .doesNotContain(DOMESTIC_TOKEN, GLOBAL_TOKEN, MESSAGE);
            assertThat(jdbc.queryForObject("""
                    select count(*) from credential_use_log where credential_id=? and execution_scope='APP'
                        and source_app_id=1 and execution_tenant_id=1 and actor_type='SYSTEM' and actor_id is null
                    """, Long.class, domestic.id())).isPositive();

            var manual = delivery(1L, "ALIYUN_GLOBAL", "+85251234567");
            assertThat(application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, manual.id())).status())
                    .isEqualTo(MessageDeliveryStatus.SENT);
            var globalWire = RECEIVER.next();
            assertThat(globalWire.path()).isEqualTo("/sms/sendBatchMessageToGlobe");
            assertThat(globalWire.payload().path("apiCode").asString()).isEqualTo("960");
            assertThat(globalWire.payload().path("to").asString()).isEqualTo("+85251234567");
            assertThat(globalWire.payload().path("token").asString()).isEqualTo(GLOBAL_TOKEN);
            assertThat(globalWire.payload().path("from").asString()).isEqualTo("Fixture");
            assertThat(globalWire.payload().path("type").asString()).isEqualTo("NOTIFY");
            assertThat(globalWire.payload().path("taskId").asString()).isEqualTo(manual.id().toString());
            assertThat(globalWire.payload().path("region").asString()).isEqualTo("ap-southeast-5");
            assertThat(globalWire.payload().path("endpointOverride").asString()).isEqualTo("dysmsapi.ap-southeast-5.aliyuncs.com");
            assertThat(globalWire.authorization()).isFalse();

            verifyReviewRegressions(operator);

            RECEIVER.responseCode("209");
            var known = delivery(1L, "ALIYUN_GLOBAL", "+85251234567");
            handler.handle(job(1L, known.id()));
            assertThat(RECEIVER.next()).isNotNull();
            assertThat(current(known).status()).isEqualTo(MessageDeliveryStatus.RETRYING);
            assertThat(notifications.hasWrappedSmsEffectFence(1L, 1L, known.id())).isFalse();
            assertThat(current(known).providerErrorMessage()).doesNotContain(GLOBAL_TOKEN, MESSAGE);

            RECEIVER.responseCode(null);
            var unknown = delivery(1L, "ALIYUN_DOMESTIC", "+8615850570616");
            var unknownJob = job(1L, unknown.id());
            handler.handle(unknownJob);
            assertThat(RECEIVER.next()).isNotNull();
            assertThat(current(unknown).status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
            assertThat(notifications.hasWrappedSmsEffectFence(1L, 1L, unknown.id())).isTrue();
            int afterUnknown = RECEIVER.connections();
            handler.handle(unknownJob);
            application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, unknown.id()));
            assertThat(RECEIVER.connections()).isEqualTo(afterUnknown);

            RECEIVER.responseCode("200");
            BEFORE_WIRE.set(() -> credentials.rotate(operator, new RotateCredentialCommand(appScope, domestic.id(),
                    domestic.versionNo(), new CredentialMaterial.ApiKey("synthetic-wrapped-rotated-key"), null)));
            var stale = delivery(1L, "ALIYUN_DOMESTIC", "+8615850570616");
            handler.handle(job(1L, stale.id()));
            assertThat(current(stale).providerErrorCode()).isEqualTo("NOTIFICATION_PROVIDER_REJECTED");
            assertThat(RECEIVER.connections()).isEqualTo(afterUnknown);

            BEFORE_WIRE.set(() -> credentials.changeStatus(operator, appScope, domestic.id(), domestic.versionNo() + 1, CredentialStatus.REVOKED));
            var revoked = delivery(1L, "ALIYUN_DOMESTIC", "+8615850570616");
            handler.handle(job(1L, revoked.id()));
            assertThat(current(revoked).providerErrorCode()).isEqualTo("NOTIFICATION_PROVIDER_REJECTED");
            assertThat(RECEIVER.connections()).isEqualTo(afterUnknown);
            assertThat(log.list).extracting(ILoggingEvent::getFormattedMessage)
                    .allSatisfy(message -> assertThat(message).doesNotContain(DOMESTIC_TOKEN, GLOBAL_TOKEN, MESSAGE));
        } finally {
            appLog.detachAppender(log);
            log.stop();
        }
    }

    private void verifyReviewRegressions(SecurityContext operator) {
        org.junit.jupiter.api.Assertions.assertAll(
                () -> publicLiveTests(operator),
                () -> rejectsSubstitutedDestination(false),
                () -> rejectsSubstitutedDestination(true),
                () -> preservesOrdinarySmsLifecycle(),
                () -> keepsTheRunningEffectEligibleForItsReceipt(operator));
    }

    private void publicLiveTests(SecurityContext operator) throws Exception {
        var draft = template(1L, "ALIYUN_DOMESTIC");
        notifications.saveTemplate(draft);
        var templateResult = liveTest(operator, "/templates/" + draft.id() + "/test");
        var templateWire = receivedIfSent(templateResult);
        var published = application.publishTemplate(new PublishMessageTemplateCommand(operator, MetadataScope.TENANT, draft.id()));
        var binding = new RecipientStrategyBinding("FIXED_RECIPIENTS", List.of(MessageChannel.SMS), true,
                Map.of("recipients", List.of(Map.of("recipientType", "PHONE_NUMBER", "recipientId", "+8615850570616",
                        "channels", List.of("SMS")))));
        var rule = application.createEventRule(new CreateMessageEventRuleCommand(operator, MetadataScope.TENANT,
                "wrapped_sms_public_test", "SMS test", MessageTriggerKey.event("fixture.sms-live-test", 1),
                null, null, List.of(new TemplateBinding(MessageChannel.SMS, published.templateCode(), true)), List.of(binding), 0));
        var head = application.eventRulePublication(operator, rule);
        application.publishEventRule(operator, rule.id(), rule.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString());
        var ruleResult = liveTest(operator, "/event-rules/" + rule.id() + "/test");
        var ruleWire = receivedIfSent(ruleResult);
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(templateResult.path("deliveries").get(0).path("status").asString()).isEqualTo("SENT"),
                () -> assertThat(ruleResult.path("deliveries").get(0).path("status").asString()).isEqualTo("SENT"),
                () -> assertThat(templateWire).isNotNull(),
                () -> assertThat(ruleWire).isNotNull());
        assertThat(templateWire.payload().path("signName").asString()).isEqualTo("Public sign");
        assertThat(ruleWire.payload().path("signName").asString()).isEqualTo("Public sign");

        var ordinary = template(1L, "TENCENT");
        notifications.saveTemplate(ordinary);
        int connections = RECEIVER.connections();
        assertThat(liveTest(operator, "/templates/" + ordinary.id() + "/test").path("deliveries").get(0)
                .path("status").asString()).isEqualTo("SENT");
        assertThat(RECEIVER.connections()).isEqualTo(connections);
    }

    private tools.jackson.databind.JsonNode liveTest(SecurityContext operator, String path) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/notifications" + path + "?ownerScope=TENANT"))
                    .header("Authorization", "Bearer " + tokens.issueToken(operator).accessToken())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""
                            {"liveSend":true,"testChannel":"SMS","variables":{},"testSignName":"Public sign",
                             "testRecipient":{"phoneNumber":"+8615850570616"}}
                            """)).build();
            var result = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
            return new JsonMapper().readTree(result.body()).path("data");
        }
    }

    private ControlledWrappedSmsReceiver.Request receivedIfSent(tools.jackson.databind.JsonNode result) throws Exception {
        return "SENT".equals(result.path("deliveries").get(0).path("status").asString()) ? RECEIVER.next() : null;
    }

    private void rejectsSubstitutedDestination(boolean changeRoute) throws Exception {
        String explicit = changeRoute ? null : "ALIYUN_DOMESTIC";
        var delivery = delivery(1L, explicit, "+8615850570616");
        var job = job(1L, delivery.id());
        var claimed = delivery.markSending(clock.instant());
        assertThat(notifications.compareAndSetSecretDelivery(1L, delivery.versionNo(), claimed)).isTrue();
        var command = new SendMessageCommand(1L, 1L, delivery.id(), MessageChannel.SMS, "sms-router", null,
                delivery.recipientType(), delivery.recipientId(), delivery.recipientAddressHash(), delivery.recipientAddressMask(),
                false, null, MESSAGE, null, "Fixture", Map.of(), "fixture", SmsProviderSendMode.DIRECT_CONTENT, explicit, Map.of());
        var execution = new NotificationProviderExecution(executionContexts.restore(job), claimed.versionNo(),
                new NotificationProviderExecution.JobAttempt(job.jobId(), job.attempts()), clock.instant().plusSeconds(30));
        var request = changeRoute
                ? new AliyunWrappedSmsRequest("960", null, null, null, null, MESSAGE,
                        RECEIVER.uri("/sms/sendBatchMessageToGlobe").toString(), "+8615850570616", "Fixture", "NOTIFY",
                        null, null, null, "ap-southeast-5", "dysmsapi.ap-southeast-5.aliyuncs.com")
                : new AliyunWrappedSmsRequest("959", "15999999999", "Fixture", null, null, MESSAGE);
        int before = RECEIVER.connections();
        var result = gateway.send(changeRoute ? "ALIYUN_GLOBAL" : "ALIYUN_DOMESTIC", command, execution, request);
        if (RECEIVER.connections() > before) RECEIVER.next();
        assertThat(RECEIVER.connections()).isEqualTo(before);
        assertThat(result.code()).isEqualTo("REJECTED");
    }

    private void preservesOrdinarySmsLifecycle() {
        var explicit = delivery(1L, "TENCENT", "+85250000001");
        var claim = explicit.markSending(clock.instant());
        assertThat(notifications.compareAndSetSecretDelivery(1L, explicit.versionNo(), claim)).isTrue();
        var explicitResult = handler.handle(job(1L, explicit.id()));
        var implicit = delivery(1L, null, "+85250000001");
        jdbc.update("update message_delivery set attempts=max_attempts where id=?", implicit.id());
        var implicitResult = handler.handle(job(1L, implicit.id()));
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(explicitResult.succeeded()).isTrue(),
                () -> assertThat(current(explicit).status()).isEqualTo(MessageDeliveryStatus.SENT),
                () -> assertThat(implicitResult.retryable()).isTrue(),
                () -> assertThat(current(implicit).status()).isEqualTo(MessageDeliveryStatus.FAILED));
    }

    private void keepsTheRunningEffectEligibleForItsReceipt(SecurityContext operator) throws Exception {
        var delivery = delivery(1L, "ALIYUN_DOMESTIC", "+8615850570616");
        var statusSeenWithoutProvider = new AtomicReference<MessageDeliveryStatus>();
        RECEIVER.beforeReply(() -> {
            var target = AopTestUtils.<NotificationApplicationService>getUltimateTargetObject(application);
            Object providers = ReflectionTestUtils.getField(target, "channelPorts");
            try {
                ReflectionTestUtils.setField(target, "channelPorts", Map.of());
                jdbc.update("update message_delivery set updated_at=now()-interval '90 seconds' where id=?", delivery.id());
                statusSeenWithoutProvider.set(application.dispatchDelivery(new DispatchMessageDeliveryCommand(operator, delivery.id())).status());
            } finally {
                ReflectionTestUtils.setField(target, "channelPorts", providers);
            }
        });
        handler.handle(job(1L, delivery.id()));
        assertThat(RECEIVER.next()).isNotNull();
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(statusSeenWithoutProvider.get()).isEqualTo(MessageDeliveryStatus.SENDING),
                () -> assertThat(current(delivery).status()).isEqualTo(MessageDeliveryStatus.SENT));
    }

    private SecurityContext session() {
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(admin, 1L, apps.requireAppContext(1L));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private MessageDelivery delivery(Long appId, String route, String phone) {
        var now = clock.instant();
        var template = template(appId, route);
        long templateId = template.id();
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var request = MessageRequest.create(MybatisPlusIdGenerator.nextId(), 1L, appId, MessageRequestSource.SYSTEM,
                null, null, null, MessageType.VERIFICATION, "wrapped-sms-fixture", "fixture", "wrapped-sms:" + templateId,
                "{}", null, "wrapped-sms-fixture", "SYSTEM", null, "fixture:wrapped-sms", now);
        long challengeId = MybatisPlusIdGenerator.nextId();
        var challenge = VerificationChallenge.pending(challengeId, 1L, appId, null, VerificationChannel.SMS,
                VerificationPurpose.of("LOGIN"), VerificationSubjectType.SYS_USER, admin.toString(), "login", Long.toString(challengeId),
                phone, phone, HASH, "synthetic-mask", "b".repeat(64), now.plusSeconds(120), "fixture:wrapped-sms", now);
        long deliveryId = MybatisPlusIdGenerator.nextId();
        String sealed = secretCodec.seal(1L, appId, deliveryId, now.plusSeconds(120),
                new JsonMapper().writeValueAsString(Map.of("body", MESSAGE, "payload", "{}")));
        var delivery = MessageDelivery.pending(deliveryId, 1L, request.id(), MessageChannel.SMS, templateId,
                template.templateCode(), 1, MessageContentFormat.PLAIN_TEXT, RecipientType.PHONE_NUMBER,
                Long.toString(challengeId), HASH, "synthetic-mask", false, null, "[REDACTED]", sealed, null, 2, now);
        transactions.executeWithoutResult(status -> {
            notifications.saveTemplate(template);
            verification.saveChallenge(challenge);
            notifications.saveRequestIfAbsent(request);
            notifications.saveDelivery(delivery);
        });
        return delivery;
    }

    private MessageTemplate template(Long appId, String route) {
        long templateId = MybatisPlusIdGenerator.nextId();
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var settings = new java.util.LinkedHashMap<String, String>();
        settings.put("providerSendMode", "DIRECT_CONTENT");
        settings.put("signName", "Fixture");
        if (route != null) settings.put("providerRoute", route);
        return MessageTemplate.draft(templateId, appId, 1L, "wrapped-sms-" + templateId, "Fixture SMS",
                MessageChannel.SMS, MessageType.VERIFICATION, MessageContentFormat.PLAIN_TEXT, "zh-HK", 1,
                null, "Verification text", null, "{}", new JsonMapper().writeValueAsString(settings), admin, clock.instant());
    }

    private AsyncJob job(Long appId, Long deliveryId) {
        return job(appId, 1L, deliveryId);
    }

    private AsyncJob job(Long appId, Long tenantId, Long deliveryId) {
        Long id = MybatisPlusIdGenerator.nextId();
        var job = AsyncJob.create(tenantId, appId, id, NotificationSendJobHandler.JOB_TYPE, "message_delivery",
                deliveryId.toString(), Map.of("deliveryId", deliveryId.toString()), 2, "notification:delivery:" + deliveryId,
                AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(2), "wrapped-sms-fixture", clock.instant());
        return transactions.execute(status -> {
            jobs.insert(job);
            return jobs.claimById(id, clock.instant()).orElseThrow();
        });
    }

    private MessageDelivery current(MessageDelivery delivery) {
        return notifications.findDeliveryById(1L, delivery.id()).orElseThrow();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ControlledNetwork {
        @Bean
        io.saasforge.event.catalog.EventDefinitionProvider smsTestEvent() {
            return new io.saasforge.event.catalog.EventDefinitionProvider() {
                @Override public String sourceModule() { return "fixture"; }
                @Override public String providerId() { return "wrapped-sms-fixture"; }
                @Override public List<io.saasforge.event.catalog.EventDefinition> definitions() {
                    return List.of(new io.saasforge.event.catalog.EventDefinition("fixture.sms-live-test",
                            "Fixture SMS live test", "Fixture SMS live test", sourceModule(), "fixture", 1, true, Map.of()));
                }
            };
        }

        @Bean
        SmsSender ordinarySmsSender() {
            return new SmsSender() {
                @Override public String providerCode() { return "fixture-tencent"; }
                @Override public String providerRoute() { return "TENCENT"; }
                @Override public int order() { return 50; }
                @Override public boolean supports(SmsSenderContext context) {
                    return "TENCENT".equals(context.command().providerRoute())
                            || context.command().providerRoute() == null && "+85250000001".equals(context.phoneNumber());
                }
                @Override public SendMessageResult send(SmsSenderContext context) {
                    return "TENCENT".equals(context.command().providerRoute())
                            ? new SendMessageResult(true, null, "ACCEPTED", null, null)
                            : new SendMessageResult(false, null, "REJECTED", "TENCENT_REJECTED", "SMS rejected");
                }
            };
        }

        @Bean
        AliyunWrappedSmsGateway controlledGateway(AliyunWrappedSmsProperties properties, ManagedWrappedSmsCredentials credentials,
                Clock clock) {
            return new HttpAliyunWrappedSmsGateway(properties, credentials, new BoundedPinnedHttpTransport(RECEIVER.sslContext()),
                    (uri, timeout) -> {
                        BEFORE_WIRE.getAndSet(() -> { }).run();
                        return List.of(InetAddress.getLoopbackAddress());
                    }, clock);
        }
    }

    private static ControlledWrappedSmsReceiver receiver() {
        try {
            return new ControlledWrappedSmsReceiver();
        } catch (IOException invalid) {
            throw new IllegalStateException(invalid);
        }
    }
}
