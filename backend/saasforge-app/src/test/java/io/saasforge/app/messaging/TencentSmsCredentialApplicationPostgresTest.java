package io.saasforge.app.messaging;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import org.springframework.boot.test.web.server.LocalServerPort;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import io.saasforge.app.credential.tencentsms.JdbcTencentSmsOwner;
import io.saasforge.app.credential.tencentsms.TencentSmsManagement;
import io.saasforge.notification.adapter.channel.sms.tencent.SwitchingTencentCloudSmsGateway;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.app.credential.tencentsms.ManagedTencentSmsCredentials;
import io.saasforge.app.credential.tencentsms.TencentSmsRegistration;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credentials.maintenance.CredentialMaintenanceAsyncJobHandler;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.messaging.asynctask.AsyncJobMessageHandler;
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.messaging.port.MessageOutboxRepository;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.SmsSenderContext;
import io.saasforge.notification.adapter.channel.sms.tencent.SdkTencentCloudSmsGateway;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsSender;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.adapter.retention.NotificationDeleteRetentionContributor;
import io.saasforge.notification.application.CreateMessageTemplateCommand;
import io.saasforge.notification.application.DispatchMessageDeliveryCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationSecretCodec;
import io.saasforge.notification.application.PublishMessageTemplateCommand;
import io.saasforge.notification.application.SendManualNotificationCommand;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationExecutionContextPort;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Denied;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Target;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Unknown;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsRequest;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import io.saasforge.testsupport.PlatformSchemaFixture;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(classes = {SaaSForgeApplication.class, TencentSmsCredentialApplicationPostgresTest.Controlled.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "saasforge.redis.enabled=false", "saasforge.messaging.enabled=true", "saasforge.messaging.outbox.enabled=false",
        "saasforge.messaging.consumer.enabled=false", "saasforge.scheduled-task.bootstrap-enabled=false",
        "saasforge.scheduled-task.registry-reconciler.enabled=false", "saasforge.bootstrap.admin.enabled=true",
        "saasforge.bootstrap.admin.execution-id=fixture:tencent-sms-owner", "saasforge.notification.sms.tencent.enabled=false",
        "saasforge.verification.code-secret=synthetic-test-verification-code-secret"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class TencentSmsCredentialApplicationPostgresTest {
    private static final boolean REAL_KAFKA = Boolean.getBoolean("saasforge.nativeTencentSms.realKafka");
    private static final long TENANT = 1L;
    private static final long THREAD_APP = 11L;
    private static final long MQ_APP = 22L;
    private static final String PHONE = "+85250000017";
    private static final String TEMPLATE = "1234";
    private static final String ACCESS = "synthetic-application-tencent-access";
    private static final String SECRET = "synthetic-application-tencent-secret";
    private static final String SESSION = "synthetic-application-tencent-session";
    private static final String ROUTE = "TENCENT_CLOUD";
    private static final Endpoint ENDPOINT = endpoint();
    private static final AtomicInteger FALLBACK = new AtomicInteger();

    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(
            System.getProperty("saasforge.nativeTencentSms.postgresImage", "postgres:16-alpine"));

    @LocalServerPort int port;
    @Autowired AuthTokenService tokens;
    private Long providerId;
    private Long originalRegistrationId;
    @Autowired ApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired IamAuthenticationService authentication;
    @Autowired AppContextResolver apps;
    @Autowired RefreshSessionService sessions;
    @Autowired CredentialManagementService credentials;
    @Autowired ManagedTencentSmsCredentials managed;
    @Autowired JdbcTencentSmsOwner journal;
    @Autowired SdkTencentCloudSmsGateway gateway;
    @Autowired NotificationApplicationService notifications;
    @Autowired NotificationSecretCodec secretCodec;
    @Autowired AsyncJobWorker worker;
    @Autowired CredentialMaintenanceAsyncJobHandler maintenanceHandler;
    @Autowired @Qualifier("notificationOperationalRetentionContributor") NotificationDeleteRetentionContributor retention;
    @MockitoSpyBean NotificationRepository deliveries;
    @Autowired NotificationProviderBindingCatalog catalog;
    @Autowired NotificationExecutionContextPort executionContexts;
    @Autowired NotificationSendJobHandler handler;
    @Autowired AsyncJobRepository jobs;
    @Autowired AsyncJobMessageHandler mqHandler;
    @Autowired MessageOutboxRepository outbox;
    @Autowired Clock clock;
    @MockitoSpyBean(name = "asyncJobTrigger") AsyncJobTrigger trigger;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.messaging.outbox.enabled", () -> REAL_KAFKA);
        registry.add("saasforge.messaging.consumer.enabled", () -> REAL_KAFKA);
        registry.add("saasforge.messaging.consumer.worker-group", () -> PersistentMessagingAcceptanceFixture.NOTIFICATION_WORKERS);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> "Synthetic-" + UUID.randomUUID());
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @AfterAll
    static void close() {
        ENDPOINT.close();
    }

    @Test
    void threadAndMqUseActualOwnedAttemptsAndProtectTheOriginalNativeEffect(CapturedOutput output) throws Exception {
        assertThat(jdbc.queryForObject("""
                select to_regclass('notification_tencent_sms_registration') is not null
                    and to_regclass('notification_tencent_sms_delivery_pin') is not null
                    and to_regclass('notification_tencent_sms_effect') is not null
                """, Boolean.class)).isTrue();
        for (long appId : List.of(THREAD_APP, MQ_APP)) {
            PlatformSchemaFixture.seedScope(jdbc.getDataSource(), appId, TENANT);
            jdbc.update("""
                    insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                    values (?, ?, ?, 'ACTIVE', now(), now(), now())
                    """, appId + 900, TENANT, appId);
        }
        PersistentMessagingAcceptanceFixture.registerActor(jdbc);
        var operator = operator();
        String token = tokens.issueToken(operator).accessToken();
        assertThat(api("GET", "", null, null).statusCode()).isEqualTo(401);
        jdbc.update("insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) values(?, ?, ?, 'ACTIVE',now(),now())",
                99123L, PersistentMessagingAcceptanceFixture.ACTOR, TENANT);
        var restricted = authentication.createSecurityContext(PersistentMessagingAcceptanceFixture.ACTOR, TENANT, apps.requireAppContext(1L));
        var restrictedSession = sessions.create(new CreateRefreshSessionCommand(restricted, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        String restrictedBearer = tokens.issueToken(restricted.withSessionId(restrictedSession.sessionId())).accessToken();
        assertThat(api("GET", "", null, restrictedBearer).statusCode()).isEqualTo(403);
        assertThat(api("POST", "", configuration(Set.of(TEMPLATE)), restrictedBearer).statusCode()).isEqualTo(403);
        assertThat(api("GET", "", null, token).statusCode()).isEqualTo(200);
        var created = api("POST", "", configuration(Set.of(TEMPLATE)), token);
        assertThat(created.statusCode()).isEqualTo(200);
        var provider = new JsonMapper().readTree(created.body()).path("data");
        providerId = Long.valueOf(provider.path("providerId").asString());
        originalRegistrationId = Long.valueOf(provider.path("revisions").get(0).path("registrationId").asString());
        assertThat(api("PUT", "/app-selections/" + THREAD_APP,
                Map.of("providerId", providerId.toString(), "revision", "1", "expectedVersion", "0"), token).statusCode()).isEqualTo(403);
        for (long app : List.of(THREAD_APP, MQ_APP)) {
            assertThat(api("PUT", "/app-grants/" + app,
                    Map.of("providerId", providerId.toString(), "expectedVersion", "0", "authorized", true), token).statusCode()).isEqualTo(200);
            assertThat(api("PUT", "/app-selections/" + app,
                    Map.of("providerId", providerId.toString(), "revision", "1", "expectedVersion", "0"), token).statusCode()).isEqualTo(200);
        }
        assertThat(api("PUT", "/app-selections/" + THREAD_APP,
                Map.of("providerId", providerId.toString(), "revision", "1", "expectedVersion", "0"), token).statusCode()).isEqualTo(409);
        assertThat(api("PUT", "/app-selections/" + THREAD_APP,
                Map.of("providerId", providerId, "revision", "1", "expectedVersion", "1"), token).statusCode()).isEqualTo(400);
        var key = credentials.create(operator, new CreateCredentialCommand(CredentialScope.global(), "native-tencent-fixture",
                "Tencent SMS fixture", new CloudAccessKey(CloudVendor.TENCENT, ACCESS, SECRET, SESSION,
                clock.instant().plusSeconds(300)), null));

        String threadTemplate = publishTemplate(THREAD_APP, ROUTE);
        String mqTemplate = publishTemplate(MQ_APP, ROUTE);
        String fallbackTemplate = publishTemplate(THREAD_APP, "OTHER_SMS");
        String implicitTemplate = publishTemplate(THREAD_APP, null);

        var catalogAccess = authentication.createSecurityContext(operator.actor().actorId(), TENANT, apps.requireAppContext(THREAD_APP));
        var resourceOwner = new NativeMetadataOwner(MetadataScope.TENANT, THREAD_APP, TENANT);
        var global = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
        assertThat(catalog.candidates(catalogAccess, resourceOwner, MessageChannel.SMS, 0, 10, "").items()).isEmpty();
        var missingBinding = admit(THREAD_APP, implicitTemplate);
        assertThat(journal.findPin(TENANT, THREAD_APP, missingBinding.id())).get().satisfies(pin -> {
            assertThat(pin.registrationId()).isEqualTo(originalRegistrationId);
            assertThat(pin.bindingId()).isNull();
            assertThat(pin.bindingGeneration()).isNull();
        });
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(current(missingBinding).providerErrorCode()).isEqualTo("TENCENT_SMS_CREDENTIAL_DENIED"));
        assertThat(ENDPOINT.calls.get()).isZero();
        assertThat(FALLBACK.get()).isZero();

        var wrongVendor = credentials.create(operator, new CreateCredentialCommand(CredentialScope.global(), "wrong-tencent-vendor",
                "Wrong Tencent vendor", new CloudAccessKey(CloudVendor.ALIYUN, ACCESS, SECRET, null, null), null));
        assertThat(api("PUT", "/" + providerId + "/revisions/1/binding",
                Map.of("credentialId", wrongVendor.id().toString()), token).statusCode()).isIn(400, 403, 409);
        assertThat(api("PUT", "/" + providerId + "/revisions/1/binding",
                Map.of("credentialId", key.id().toString()), token).statusCode()).isEqualTo(200);
        var originalBinding = context.getBean(CredentialBindingRepository.class).findActiveConsumer(CredentialScope.global(),
                managed.registration().consumer(), TencentSmsRegistration.PURPOSE).orElseThrow();
        assertThat(catalog.findExact(catalogAccess, resourceOwner, MessageChannel.SMS, global, ROUTE, "managed:" + originalRegistrationId + ":1"))
                .get().satisfies(definition -> {
                    assertThat(definition.configurationRevision()).isEqualTo(managed.registration().policy().securityConfigurationDigest());
                    assertThat(definition.toString()).doesNotContain("Fixture Sign", "1400123456", ENDPOINT.origin.toString());
                });
        var thread = admit(THREAD_APP, threadTemplate);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(current(thread).status()).isEqualTo(MessageDeliveryStatus.SENT));
        assertThat(job(thread).triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(journal.findPin(TENANT, THREAD_APP, thread.id()))
                .contains(new JdbcTencentSmsOwner.Pin(originalRegistrationId, 1L, originalBinding.id(), originalBinding.bindingGeneration()));
        assertThat(journal.findPin(TENANT, MQ_APP, thread.id())).isEmpty();
        assertWire();
        assertEffect(thread, THREAD_APP, job(thread), "Ok");

        verifyMq(mqTemplate, originalBinding);

        doAnswer(invocation -> {
            AsyncJob job = invocation.getArgument(0);
            return job.triggerMode() == AsyncJobTriggerMode.THREAD ? null : invocation.callRealMethod();
        }).when(trigger).trigger(any());
        var forgedDelivery = admit(THREAD_APP, threadTemplate);
        var forgedJob = claim(forgedDelivery);
        var other = admit(THREAD_APP, threadTemplate);
        var otherJob = claim(other);
        var sending = forgedDelivery.markSending(clock.instant());
        assertThat(deliveries.compareAndSetDelivery(THREAD_APP, forgedDelivery.versionNo(), sending)).isTrue();
        var realContext = executionContexts.restore(forgedJob);
        var command = notifications.ownedSmsCommand(realContext, sending.id(), sending.versionNo()).orElseThrow();
        var request = new TencentCloudSmsRequest("1400123456", PHONE, TEMPLATE, List.of("second-value", "first-value"),
                "Fixture Sign", "FixtureSender", command.traceId());
        assertThatThrownBy(() -> gateway.send(command, attempt(executionContexts.restore(otherJob), sending, otherJob), request))
                .isInstanceOf(Denied.class);
        var staleAttempt = new NotificationProviderExecution(realContext, sending.versionNo(),
                new NotificationProviderExecution.JobAttempt(forgedJob.jobId(), forgedJob.attempts() + 1), clock.instant().plusSeconds(30));
        assertThatThrownBy(() -> gateway.send(command, staleAttempt, request)).isInstanceOf(Denied.class);
        var forgedTemplate = new TencentCloudSmsRequest("1400123456", PHONE, "9999", request.templateParameters(),
                request.sign(), request.senderId(), request.sessionContext());
        assertThatThrownBy(() -> gateway.send(command, attempt(realContext, sending, forgedJob), forgedTemplate))
                .isInstanceOf(Denied.class);
        assertThat(ENDPOINT.calls.get()).isEqualTo(2);
        // An exact accepted reply publishes its delivery even if the caller stops before its usual outcome CAS.
        assertThat(gateway.send(command, attempt(realContext, sending, forgedJob), request).code()).isEqualTo("Ok");
        assertWire();
        assertThat(current(forgedDelivery).status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(notifications.dispatchDelivery(new DispatchMessageDeliveryCommand(actor(THREAD_APP), forgedDelivery.id())).status())
                .isEqualTo(MessageDeliveryStatus.SENT);
        assertEffect(forgedDelivery, THREAD_APP, forgedJob, "Ok");
        assertThat(ENDPOINT.calls.get()).isEqualTo(3);

        var lost = admit(THREAD_APP, threadTemplate);
        var lostJob = claim(lost);
        ENDPOINT.dropReply.set(true);
        assertThat(handler.handle(lostJob).succeeded()).isFalse();
        assertWire();
        assertThat(current(lost).status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
        assertEffect(lost, THREAD_APP, lostJob, null);
        handler.handle(lostJob);
        notifications.dispatchDelivery(new DispatchMessageDeliveryCommand(actor(THREAD_APP), lost.id()));
        assertThat(ENDPOINT.calls.get()).isEqualTo(4);

        verifySecretExpiry(threadTemplate, lost, lostJob);
        assertAll(
                () -> verifyStaleManualDispatchCannotReplaceReceipt(threadTemplate, output),
                () -> verifyDelayedConfirmation(threadTemplate));

        ENDPOINT.beforeWire.set(() -> credentials.changeStatus(operator, CredentialScope.global(), key.id(), key.versionNo(),
                CredentialStatus.REVOKED));
        var denied = admit(THREAD_APP, threadTemplate);
        assertThat(handler.handle(claim(denied)).succeeded()).isFalse();
        assertThat(current(denied).providerErrorCode()).isEqualTo("TENCENT_SMS_CREDENTIAL_DENIED");
        assertThat(FALLBACK.get()).isZero();
        assertThat(ENDPOINT.calls.get()).isEqualTo(8);
        assertThat(journal.find(TENANT, THREAD_APP, denied.id(), current(denied).versionNo())).isEmpty();
        var revokedBeforeLease = admit(THREAD_APP, threadTemplate);
        assertThat(handler.handle(claim(revokedBeforeLease)).succeeded()).isFalse();
        assertThat(current(revokedBeforeLease).providerErrorCode()).isEqualTo("TENCENT_SMS_CREDENTIAL_DENIED");
        assertThat(ENDPOINT.calls.get()).isEqualTo(8);
        assertThat(catalog.findExact(catalogAccess, resourceOwner, MessageChannel.SMS, global, ROUTE, "managed:" + originalRegistrationId + ":1"))
                .isEmpty();

        var pinnedBeforeReplacement = admit(THREAD_APP, implicitTemplate);
        assertThat(api("POST", "/" + providerId + "/revisions/1/binding/unbind",
                Map.of("expectedBindingId", originalBinding.id().toString(),
                        "expectedBindingVersion", Long.toString(originalBinding.versionNo())), token).statusCode()).isEqualTo(200);
        var replacementKey = credentials.create(operator, new CreateCredentialCommand(CredentialScope.global(),
                "native-tencent-fixture-replacement", "Tencent SMS replacement fixture",
                new CloudAccessKey(CloudVendor.TENCENT, ACCESS, SECRET, SESSION, clock.instant().plusSeconds(60)), null));
        assertThat(api("PUT", "/" + providerId + "/revisions/1/binding",
                Map.of("credentialId", replacementKey.id().toString()), token).statusCode()).isEqualTo(200);
        var replacement = context.getBean(CredentialBindingRepository.class).findActiveConsumer(CredentialScope.global(),
                managed.registration().consumer(), TencentSmsRegistration.PURPOSE).orElseThrow();
        assertThat(replacement.id()).isNotEqualTo(originalBinding.id());
        assertThat(handler.handle(claim(pinnedBeforeReplacement)).succeeded()).isFalse();
        assertThat(current(pinnedBeforeReplacement).providerErrorCode()).isEqualTo("TENCENT_SMS_CREDENTIAL_DENIED");
        assertThat(journal.findPin(TENANT, THREAD_APP, pinnedBeforeReplacement.id()).orElseThrow().bindingId())
                .isEqualTo(originalBinding.id());
        assertThat(ENDPOINT.calls.get()).isEqualTo(8);
        assertThat(FALLBACK.get()).isZero();

        var pinnedBeforeRevision = admit(THREAD_APP, threadTemplate);
        String secondTemplateId = "5678";
        String secondTemplate = publishTemplate(THREAD_APP, ROUTE, secondTemplateId);
        var revisedConfig = new LinkedHashMap<>(configuration(Set.of(TEMPLATE, secondTemplateId)));
        revisedConfig.put("expectedVersion", "1");
        var revised = api("PUT", "/" + providerId + "/revisions", revisedConfig, token);
        assertThat(revised.statusCode()).isEqualTo(200);
        assertThat(api("PUT", "/" + providerId + "/revisions", revisedConfig, token).statusCode()).isEqualTo(409);
        assertThat(api("PUT", "/" + providerId + "/revisions/2/binding",
                Map.of("credentialId", replacementKey.id().toString()), token).statusCode()).isEqualTo(200);
        assertThat(api("PUT", "/app-selections/" + THREAD_APP,
                Map.of("providerId", providerId.toString(), "revision", "2", "expectedVersion", "1"), token).statusCode()).isEqualTo(200);
        assertThat(handler.handle(claim(pinnedBeforeRevision)).succeeded()).isTrue();
        assertWire();
        assertThat(journal.findPin(TENANT, THREAD_APP, pinnedBeforeRevision.id()))
                .contains(new JdbcTencentSmsOwner.Pin(originalRegistrationId, 1L, replacement.id(), replacement.bindingGeneration()));
        assertEffect(pinnedBeforeRevision, THREAD_APP, job(pinnedBeforeRevision), "Ok");
        var newDelivery = admit(THREAD_APP, secondTemplate);
        assertThat(handler.handle(claim(newDelivery)).succeeded()).isTrue();
        assertWire(secondTemplateId);
        assertThat(journal.findPin(TENANT, THREAD_APP, newDelivery.id()).orElseThrow().revision()).isEqualTo(2L);
        assertThat(journal.findSelected(MQ_APP).orElseThrow().revision()).isEqualTo(1L);
        var otherAppNewTemplate = admit(MQ_APP, publishTemplate(MQ_APP, ROUTE, secondTemplateId));
        assertThat(handler.handle(claim(otherAppNewTemplate)).succeeded()).isFalse();
        assertThat(current(otherAppNewTemplate).providerErrorCode()).isEqualTo("TENCENT_SMS_CREDENTIAL_DENIED");
        assertThat(journal.findPin(TENANT, MQ_APP, otherAppNewTemplate.id()).orElseThrow().revision()).isEqualTo(1L);
        handler.handle(lostJob);
        notifications.dispatchDelivery(new DispatchMessageDeliveryCommand(actor(THREAD_APP), lost.id()));
        assertThat(ENDPOINT.calls.get()).isEqualTo(10);
        assertThat(jdbc.queryForObject("""
                select count(*) from notification_tencent_sms_action where actor_type='SYS_USER' and actor_id=?
                    and session_id=? and operation_app_id=? and operation_tenant_id=?
                """, Long.class, operator.actor().actorId(), operator.sessionId(), operator.appId(), TENANT)).isGreaterThanOrEqualTo(9L);

        assertThat(api("PUT", "/app-grants/" + THREAD_APP,
                Map.of("providerId", providerId.toString(), "expectedVersion", "1", "authorized", false), token).statusCode()).isEqualTo(200);
        var afterRevocation = admit(THREAD_APP, secondTemplate);
        assertThat(handler.handle(claim(afterRevocation)).succeeded()).isFalse();
        assertThat(current(afterRevocation).providerErrorCode()).isEqualTo("TENCENT_SMS_CREDENTIAL_DENIED");
        assertThat(ENDPOINT.calls.get()).isEqualTo(10);
        assertThat(journal.authorized(journal.findSelected(MQ_APP).orElseThrow(), MQ_APP, false)).isTrue();

        var unrelated = admit(THREAD_APP, fallbackTemplate);
        assertThat(journal.findPin(TENANT, THREAD_APP, unrelated.id())).isEmpty();
        assertThat(handler.handle(claim(unrelated)).succeeded()).isTrue();
        assertThat(current(unrelated).providerCode()).isEqualTo("other-fixture-sms");
        assertThat(FALLBACK.get()).isEqualTo(1);
        assertThat(jdbc.queryForList("""
                select distinct source_app_id from credential_use_log where credential_id=? and execution_scope='APP'
                    and actor_type='SYSTEM' and actor_id is null and execution_tenant_id=? and admission_phase='DISPATCH_ADMITTED'
                """, Long.class, key.id(), TENANT)).containsExactlyInAnyOrder(THREAD_APP, MQ_APP);
        assertThat(jdbc.queryForObject("select count(*) from message_delivery where wrapped_sms_effect_version is not null",
                Long.class)).isZero();
    }

    private void verifyMq(String template, CredentialBinding originalBinding) throws Exception {
        try (var broker = REAL_KAFKA ? RealBrokerFixture.concurrentCluster("kafka") : null) {
            var target = mqTarget(broker);
            var mq = admit(MQ_APP, template);
            var mqJob = job(mq);
            assertThat(mqJob.triggerMode()).isEqualTo(AsyncJobTriggerMode.MQ);
            assertThat(journal.findPin(TENANT, MQ_APP, mq.id()))
                    .contains(new JdbcTencentSmsOwner.Pin(originalRegistrationId, 1L, originalBinding.id(), originalBinding.bindingGeneration()));
            assertThat(journal.findPin(TENANT, THREAD_APP, mq.id())).isEmpty();
            String key = "async-job:" + mqJob.jobId();
            if (broker == null) {
                Long outboxId = jdbc.queryForObject("""
                        select outbox_id from messaging_outbox_message where source_app_id=? and message_key=?
                        """, Long.class, MQ_APP, key);
                var envelope = transactions.execute(status -> outbox.claimById(outboxId, clock.instant(), clock.instant().minusSeconds(30))
                        .orElseThrow().toEnvelope());
                mqHandler.handle(envelope);
                mqHandler.handle(envelope);
            } else {
                await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
                    assertThat(current(mq).status()).isEqualTo(MessageDeliveryStatus.SENT);
                    assertThat(job(mq).status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                    assertThat(jdbc.queryForMap("""
                            select o.status as published,c.status as consumed,c.source_app_id,c.broker_type
                            from messaging_outbox_message o join messaging_consume_log c on c.message_id=o.message_id
                            where o.tenant_id=? and o.source_app_id=? and o.message_key=?
                            """, TENANT, MQ_APP, key)).containsEntry("published", "SENT").containsEntry("consumed", "SUCCEEDED")
                            .containsEntry("source_app_id", MQ_APP).containsEntry("broker_type", "KAFKA");
                });
                for (long app : List.of(THREAD_APP, MQ_APP)) {
                    var subscription = context.getBean(MessagingSubscriptionRepository.class)
                            .findByCode(MetadataOwner.app(app), "native-tencent-mq").orElseThrow();
                    context.getBean(MessagingSubscriptionService.class).disable(actor(app), subscription.owner(), subscription.id(),
                            subscription.versionNo());
                }
            }
            assertThat(jdbc.queryForMap("""
                    select source_app_id,binding_app_id,binding_revision_id from messaging_async_job_target where job_id=?
                    """, mqJob.jobId())).containsEntry("source_app_id", MQ_APP).containsEntry("binding_app_id", MQ_APP)
                    .containsEntry("binding_revision_id", target.activeRevisionId());
            assertThat(current(mq).status()).isEqualTo(MessageDeliveryStatus.SENT);
            assertThat(job(mq).status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
            assertWire();
            assertEffect(mq, MQ_APP, job(mq), "Ok");
            context.getBean(MessagingBindingService.class).clearDefault(actor(MQ_APP), target.owner(), target.id(), target.versionNo());
        }
    }

    private MessagingBinding mqTarget(RealBrokerFixture broker) throws Exception {
        String code = "native-tencent-mq";
        if (broker == null) {
            var target = TargetDrivenDefaultPostgresTest.active(context, MetadataOwner.app(MQ_APP), code);
            return context.getBean(MessagingBindingService.class).setDefault(actor(MQ_APP), target.owner(), target.id(), target.versionNo());
        }
        String topic = "native_tencent_sms";
        for (long app : List.of(THREAD_APP, MQ_APP)) {
            broker.createTopic(PersistentMessagingAcceptanceFixture.topic(topic, app));
        }
        PersistentMessagingAcceptanceFixture.configure(context, "kafka", broker.address(), topic, "async-job", "async-job", false, code);
        var bindings = context.getBean(MessagingBindingRepository.class);
        var threadTarget = bindings.findByCode(MetadataOwner.app(THREAD_APP), code).orElseThrow();
        context.getBean(MessagingBindingService.class).clearDefault(actor(THREAD_APP), threadTarget.owner(),
                threadTarget.id(), threadTarget.versionNo());
        return bindings.findByCode(MetadataOwner.app(MQ_APP), code).orElseThrow();
    }

    private void verifySecretExpiry(String template, MessageDelivery staleCandidate, AsyncJob staleClaim) throws Exception {
        var lost = admit(THREAD_APP, template);
        var confirmed = admit(THREAD_APP, template);
        Instant expiresAt = clock.instant().plusSeconds(8);
        var lostClaim = secretClaim(lost, expiresAt, true);
        var confirmedClaim = secretClaim(confirmed, expiresAt, false);
        int calls = ENDPOINT.calls.get();

        await().atMost(Duration.ofSeconds(15)).until(() -> !clock.instant().isBefore(expiresAt));
        var job = maintenanceJob("sealed-sms-expiry");
        worker.runById(job.jobId());
        assertThat(jobs.findById(job.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);

        var lostDelivery = current(lost);
        var confirmedDelivery = current(confirmed);
        assertAll(
                () -> assertThat(lostDelivery.status()).isEqualTo(MessageDeliveryStatus.UNKNOWN),
                () -> assertThat(lostDelivery.providerErrorCode()).isEqualTo("SMS_ACCEPTANCE_UNKNOWN"),
                () -> assertThat(confirmedDelivery.status()).isEqualTo(MessageDeliveryStatus.SENT),
                () -> assertThat(confirmedDelivery.providerCode()).isEqualTo("controlled-native-tencent"),
                () -> assertThat(confirmedDelivery.providerMessageId()).isEqualTo("controlled-delivery"),
                () -> verifyRetentionProtectsUnresolved(staleCandidate, staleClaim, job));
        for (var delivery : List.of(lostDelivery, confirmedDelivery)) {
            assertThat(NotificationSecretCodec.isErased(delivery.channelPayloadSnapshot())).isTrue();
            assertThat(delivery.bodySnapshot()).isEqualTo("[REDACTED]");
            assertThat(delivery.subjectSnapshot()).isNull();
            assertThat(delivery.providerStatus()).isNull();
            assertThat(delivery.providerErrorMessage()).isNull();
            var root = deliveries.findRequestById(TENANT, THREAD_APP, delivery.requestId()).orElseThrow();
            assertThat(NotificationSecretCodec.isErased(root.variableSnapshot())).isTrue();
        }
        assertEffect(lost, THREAD_APP, lostClaim, null);
        assertEffect(confirmed, THREAD_APP, confirmedClaim, "Ok");
        handler.handle(lostClaim);
        handler.handle(confirmedClaim);
        assertThat(ENDPOINT.calls.get()).isEqualTo(calls);

    }

    private void verifyStaleManualDispatchCannotReplaceReceipt(String template, CapturedOutput output) throws Exception {
        var delivery = admit(THREAD_APP, template);
        Instant expiresAt = clock.instant().plusSeconds(8);
        protectDelivery(delivery, expiresAt);
        var job = claim(delivery);
        var releaseReply = new CountDownLatch(1);
        var releaseJournal = new CountDownLatch(1);
        var staleCas = new CountDownLatch(1);
        var releaseStaleCas = new CountDownLatch(1);
        var postReceiptCas = new CountDownLatch(1);
        var releasePostReceiptCas = new CountDownLatch(1);
        var journalPid = new AtomicInteger();
        ENDPOINT.beforeReply.set(() -> waitFor(releaseReply));
        doAnswer(invocation -> {
            MessageDelivery next = invocation.getArgument(2);
            if (next.id().equals(delivery.id()) && !TransactionSynchronizationManager.isActualTransactionActive()) {
                if (next.status() == MessageDeliveryStatus.UNKNOWN) {
                    staleCas.countDown();
                    waitFor(releaseStaleCas);
                } else if (next.status() == MessageDeliveryStatus.SENT) {
                    postReceiptCas.countDown();
                    waitFor(releasePostReceiptCas);
                }
            }
            return invocation.callRealMethod();
        }).when(deliveries).compareAndSetSecretDelivery(eq(THREAD_APP), anyLong(), any(MessageDelivery.class));

        try (var concurrent = Executors.newVirtualThreadPerTaskExecutor()) {
            var dispatch = concurrent.submit(() -> handler.handle(job));
            try {
                assertWire();
                int calls = ENDPOINT.calls.get();
                var journalLock = holdJournal(concurrent, delivery, releaseJournal, journalPid);
                releaseReply.countDown();
                awaitBlockedReceipt(journalPid.get());
                assertThat(clock.instant()).isBefore(expiresAt);
                await().atMost(Duration.ofSeconds(15)).until(() -> !clock.instant().isBefore(expiresAt));

                var manual = concurrent.submit(() -> notifications.dispatchDelivery(
                        new DispatchMessageDeliveryCommand(actor(THREAD_APP), delivery.id())));
                waitFor(staleCas);
                releaseJournal.countDown();
                journalLock.get(10, SECONDS);
                await().atMost(Duration.ofSeconds(10)).until(() -> postReceiptCas.getCount() == 0 || dispatch.isDone());
                assertEffect(delivery, THREAD_APP, job, "Ok");

                releaseStaleCas.countDown();
                var manualResult = manual.get(10, SECONDS);
                releasePostReceiptCas.countDown();
                var originalResult = dispatch.get(10, SECONDS);
                assertAll(
                        () -> assertThat(originalResult.succeeded()).isTrue(),
                        () -> assertThat(manualResult.status()).isEqualTo(MessageDeliveryStatus.SENT),
                        () -> assertThat(current(delivery).status()).isEqualTo(MessageDeliveryStatus.SENT),
                        () -> assertThat(current(delivery).providerMessageId()).isEqualTo("controlled-delivery"),
                        () -> assertThat(NotificationSecretCodec.isErased(current(delivery).channelPayloadSnapshot())).isTrue(),
                        () -> assertThat(ENDPOINT.calls.get()).isEqualTo(calls),
                        () -> assertThat(output.getAll().lines()
                                .filter(line -> line.contains("notificationDeliveryDispatched") && line.contains("deliveryId=" + delivery.id() + " "))
                                .toList()).singleElement().asString().contains("status=SENT", "providerCode=controlled-native-tencent"));
            } finally {
                releaseReply.countDown();
                releaseJournal.countDown();
                releaseStaleCas.countDown();
                releasePostReceiptCas.countDown();
            }
        }
    }

    private void verifyDelayedConfirmation(String template) throws Exception {
        var paired = admit(THREAD_APP, template, List.of(PHONE, "+85250000018"));
        var delivery = paired.getFirst();
        var sibling = paired.getLast();
        Instant expiresAt = clock.instant().plusSeconds(10);
        protectDelivery(delivery, expiresAt);
        protectDeliverySnapshot(sibling, expiresAt);
        var job = claim(delivery);
        var platform = maintenanceJob("delayed-sms-confirmation");
        var runningMaintenance = transactions.execute(status -> jobs.claimById(platform.jobId(), clock.instant()).orElseThrow());
        var releaseReply = new CountDownLatch(1);
        var releaseJournal = new CountDownLatch(1);
        var journalPid = new AtomicInteger();
        var manualVersion = new AtomicLong();
        var cleanupVersion = new AtomicLong();
        ENDPOINT.beforeReply.set(() -> waitFor(releaseReply));
        try (var concurrent = Executors.newVirtualThreadPerTaskExecutor()) {
            var dispatch = concurrent.submit(() -> handler.handle(job));
            try {
                assertWire();
                int calls = ENDPOINT.calls.get();
                var journalLock = holdJournal(concurrent, delivery, releaseJournal, journalPid);
                transactions.executeWithoutResult(status -> {
                    assertThat(deliveries.lockRequestForDeliveryRecovery(TENANT, THREAD_APP, delivery.requestId())).isTrue();
                    int rootPid = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
                    releaseReply.countDown();
                    // The SDK has decoded the accepted reply once this backend reaches its first owner or journal lock.
                    awaitBlockedReceipt(rootPid, journalPid.get());
                    assertThat(clock.instant()).isBefore(expiresAt);
                    await().atMost(Duration.ofSeconds(15)).until(() -> !clock.instant().isBefore(expiresAt));
                    var manual = notifications.dispatchDelivery(new DispatchMessageDeliveryCommand(actor(THREAD_APP), delivery.id()));
                    assertThat(manual.status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
                    manualVersion.set(manual.versionNo());
                    assertThat(manual.providerErrorMessage()).isEqualTo("secret notification delivery failed");
                    assertThat(current(sibling).status()).isEqualTo(MessageDeliveryStatus.PENDING);
                    assertThat(NotificationSecretCodec.isSecret(deliveries.findRequestById(TENANT, THREAD_APP,
                            delivery.requestId()).orElseThrow().variableSnapshot())).isTrue();
                    assertThat(maintenanceHandler.handle(runningMaintenance).succeeded()).isTrue();
                    cleanupVersion.set(current(delivery).versionNo());
                    assertThat(current(delivery).providerErrorMessage()).isEqualTo(manual.providerErrorMessage());
                    assertThat(current(sibling).status()).isEqualTo(MessageDeliveryStatus.FAILED);
                    assertThat(current(delivery).status()).isEqualTo(MessageDeliveryStatus.UNKNOWN);
                    assertThat(NotificationSecretCodec.isErased(current(delivery).channelPayloadSnapshot())).isTrue();
                    assertEffect(delivery, THREAD_APP, job, null);
                });

                releaseJournal.countDown();
                journalLock.get(10, SECONDS);
                var result = dispatch.get(10, SECONDS);
                assertEffect(delivery, THREAD_APP, job, "Ok");
                var recovered = current(delivery);
                assertAll(
                        () -> assertThat(cleanupVersion.get()).isEqualTo(manualVersion.get()),
                        () -> assertThat(result.succeeded()).isTrue(),
                        () -> assertThat(recovered.status()).isEqualTo(MessageDeliveryStatus.SENT),
                        () -> assertThat(recovered.providerMessageId()).isEqualTo("controlled-delivery"),
                        () -> assertThat(recovered.providerStatus()).isNull(),
                        () -> assertThat(recovered.bodySnapshot()).isEqualTo("[REDACTED]"),
                        () -> assertThat(NotificationSecretCodec.isErased(recovered.channelPayloadSnapshot())).isTrue(),
                        () -> assertThat(NotificationSecretCodec.isErased(deliveries.findRequestById(TENANT, THREAD_APP,
                                delivery.requestId()).orElseThrow().variableSnapshot())).isTrue());
                handler.handle(job);
                notifications.dispatchDelivery(new DispatchMessageDeliveryCommand(actor(THREAD_APP), delivery.id()));
                assertThat(ENDPOINT.calls.get()).isEqualTo(calls);
            } finally {
                releaseReply.countDown();
                releaseJournal.countDown();
            }
        }
    }

    private Future<?> holdJournal(ExecutorService concurrent, MessageDelivery delivery, CountDownLatch releaseJournal,
            AtomicInteger journalPid) {
        var locked = new CountDownLatch(1);
        var journalLock = concurrent.submit(() -> transactions.executeWithoutResult(status -> {
            journalPid.set(jdbc.queryForObject("select pg_backend_pid()", Integer.class));
            jdbc.queryForObject("""
                    select delivery_version from notification_tencent_sms_effect
                    where tenant_id=? and source_app_id=? and delivery_id=? for update
                    """, Long.class, TENANT, THREAD_APP, delivery.id());
            locked.countDown();
            waitFor(releaseJournal);
        }));
        waitFor(locked);
        return journalLock;
    }

    private void awaitBlockedReceipt(int firstBlocker, int... additionalBlockers) {
        int secondBlocker = additionalBlockers.length == 0 ? firstBlocker : additionalBlockers[0];
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(jdbc.queryForObject("""
                select exists(select 1 from pg_stat_activity where datname=current_database()
                    and wait_event_type='Lock' and pg_blocking_pids(pid) && array[?,?])
                """, Boolean.class, firstBlocker, secondBlocker)).isTrue());
    }

    private static void waitFor(CountDownLatch latch) {
        try {
            if (!latch.await(25, SECONDS)) throw new IllegalStateException("Controlled SMS race gate timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Controlled SMS race gate interrupted", interrupted);
        }
    }

    private AsyncJob maintenanceJob(String purpose) {
        var maintenance = new SubmitAsyncJobCommand(TENANT, null, CredentialMaintenanceAsyncJobHandler.JOB_TYPE,
                "credential_maintenance", purpose, Map.of(), 3, "fixture-" + purpose,
                AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(1), null, false, ExecutionScope.PLATFORM);
        var job = AsyncJob.create(maintenance, MybatisPlusIdGenerator.nextId(), AsyncJobRequester.system(), null, clock.instant());
        transactions.executeWithoutResult(status -> jobs.insert(job));
        return job;
    }

    private void verifyRetentionProtectsUnresolved(MessageDelivery lost, AsyncJob lostClaim, AsyncJob maintenance) {
        var lostRoot = deliveries.findRequestById(TENANT, THREAD_APP, lost.requestId()).orElseThrow();
        deliveries.saveRequest(lostRoot.failed(clock.instant()));
        // A stale terminal projection must not remove the original unresolved effect's owner.
        jdbc.update("update message_delivery set status='FAILED' where id=? and tenant_id=?", lost.id(), TENANT);
        var now = clock.instant().plusSeconds(1);
        var cleanup = new RetentionCleanupContext(TENANT, THREAD_APP, maintenance.jobId(), now, now, false, RetentionResourceScope.APP);
        var deletion = transactions.execute(status -> retention.apply(cleanup, RetentionAction.DELETE, List.of(lost.requestId())));
        assertThat(deletion.deletedCount()).isZero();
        assertThat(deliveries.findRequestById(TENANT, THREAD_APP, lost.requestId())).isPresent();
        assertThat(deliveries.findDeliveryById(TENANT, lost.id())).isPresent();
        assertEffect(lost, THREAD_APP, lostClaim, null);
    }

    private AsyncJob secretClaim(MessageDelivery delivery, Instant expiresAt, boolean dropReply) throws InterruptedException {
        var protectedDelivery = protectDelivery(delivery, expiresAt);
        var job = claim(delivery);
        var sending = protectedDelivery.markSending(clock.instant());
        assertThat(deliveries.compareAndSetSecretDelivery(THREAD_APP, protectedDelivery.versionNo(), sending)).isTrue();
        var context = executionContexts.restore(job);
        var command = notifications.ownedSmsCommand(context, sending.id(), sending.versionNo()).orElseThrow();
        var request = new TencentCloudSmsRequest("1400123456", PHONE, TEMPLATE, List.of("second-value", "first-value"),
                "Fixture Sign", "FixtureSender", command.traceId());
        var attempt = new NotificationProviderExecution(context, sending.versionNo(),
                new NotificationProviderExecution.JobAttempt(job.jobId(), job.attempts()), expiresAt);
        ENDPOINT.dropReply.set(dropReply);
        if (dropReply) {
            assertThatThrownBy(() -> gateway.send(command, attempt, request)).isInstanceOf(Unknown.class);
        } else {
            assertThat(gateway.send(command, attempt, request).code()).isEqualTo("Ok");
        }
        assertWire();
        assertThat(current(delivery).status()).isEqualTo(dropReply ? MessageDeliveryStatus.SENDING : MessageDeliveryStatus.SENT);
        return job;
    }

    private MessageDelivery protectDelivery(MessageDelivery delivery, Instant expiresAt) {
        var root = deliveries.findRequestById(TENANT, THREAD_APP, delivery.requestId()).orElseThrow();
        deliveries.saveRequest(root.withVariableSnapshot(secretCodec.seal(TENANT, THREAD_APP, root.id(), expiresAt, root.variableSnapshot())));
        return protectDeliverySnapshot(delivery, expiresAt);
    }

    private MessageDelivery protectDeliverySnapshot(MessageDelivery delivery, Instant expiresAt) {
        var protectedDelivery = delivery.withSnapshots(null, "[REDACTED]", secretCodec.seal(TENANT, THREAD_APP, delivery.id(),
                expiresAt, "{\"body\":\"synthetic secret notification\",\"payload\":\"{}\"}"));
        deliveries.saveDelivery(protectedDelivery);
        return protectedDelivery;
    }

    private void assertWire() throws InterruptedException { assertWire(TEMPLATE); }

    private void assertWire(String templateId) throws InterruptedException {
        var wire = ENDPOINT.requests.poll(5, SECONDS);
        assertThat(wire).isNotNull();
        assertThat(wire.authorization()).startsWith("TC3-HMAC-SHA256 Credential=" + ACCESS);
        assertThat(wire.token()).isEqualTo(SESSION);
        assertThat(wire.region()).isEqualTo("ap-hongkong");
        var body = new JsonMapper().readTree(wire.body());
        assertThat(body.path("SmsSdkAppId").asString()).isEqualTo("1400123456");
        assertThat(body.path("SignName").asString()).isEqualTo("Fixture Sign");
        assertThat(body.path("SenderId").asString()).isEqualTo("FixtureSender");
        assertThat(body.path("TemplateId").asString()).isEqualTo(templateId);
        assertThat(body.path("TemplateParamSet").get(0).asString()).isEqualTo("second-value");
        assertThat(body.path("TemplateParamSet").get(1).asString()).isEqualTo("first-value");
        assertThat(body.path("PhoneNumberSet").get(0).asString()).isEqualTo(PHONE);
    }

    private void assertEffect(MessageDelivery delivery, long appId, AsyncJob job, String providerStatus) {
        var effect = jdbc.queryForMap("select * from notification_tencent_sms_effect where tenant_id=? and source_app_id=? and delivery_id=?",
                TENANT, appId, delivery.id());
        assertThat(effect.get("job_id")).isEqualTo(job.jobId());
        assertThat(effect.get("job_attempt")).isEqualTo(job.attempts());
        assertThat(effect.get("execution_reference").toString()).contains(job.jobId().toString());
        assertThat(effect.get("actor_id")).isNull();
        assertThat(effect.get("provider_status")).isEqualTo(providerStatus);
        assertThat(effect.toString()).doesNotContain(ACCESS, SECRET, SESSION, PHONE, "second-value");
    }

    private MessageDelivery current(MessageDelivery delivery) {
        return deliveries.findDeliveryById(TENANT, delivery.id()).orElseThrow();
    }

    private AsyncJob claim(MessageDelivery delivery) {
        return transactions.execute(status -> jobs.claimById(job(delivery).jobId(), clock.instant()).orElseThrow());
    }

    private AsyncJob job(MessageDelivery delivery) {
        Long id = jdbc.queryForObject("select job_id from async_job where job_type=? and biz_id=?", Long.class,
                NotificationSendJobHandler.JOB_TYPE, delivery.id().toString());
        return jobs.findById(id).orElseThrow();
    }

    private NotificationProviderExecution attempt(SecurityContext context, MessageDelivery delivery, AsyncJob job) {
        return new NotificationProviderExecution(context, delivery.versionNo(),
                new NotificationProviderExecution.JobAttempt(job.jobId(), job.attempts()), clock.instant().plusSeconds(30));
    }

    private Map<String, Object> configuration(Set<String> templates) {
        return Map.of("providerCode", "controlled-native-tencent", "origin", ENDPOINT.origin.toString(), "region", "ap-hongkong",
                "sdkAppId", "1400123456", "sign", "Fixture Sign", "senderId", "FixtureSender", "templateIds", templates);
    }

    private HttpResponse<String> api(String method, String suffix, Object body, String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/notifications/sms-providers/tencent-cloud-credentials" + suffix))
                .header("Content-Type", "application/json");
        if (token != null) request.header("Authorization", "Bearer " + token);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(new JsonMapper().writeValueAsString(body)));
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private SecurityContext operator() {
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(admin, TENANT, apps.requireAppContext(1L));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private static String config(String route) {
        var config = new LinkedHashMap<String, Object>();
        config.put("providerSendMode", "TEMPLATE_CODE");
        config.put("providerParameterKeys", List.of("second", "first"));
        if (route != null) config.put("providerRoute", route);
        return new JsonMapper().writeValueAsString(config);
    }

    private String publishTemplate(long appId, String route) { return publishTemplate(appId, route, TEMPLATE); }

    private String publishTemplate(long appId, String route, String templateId) {
        var user = actor(appId);
        var draft = notifications.createTemplate(new CreateMessageTemplateCommand(user, MetadataScope.TENANT,
                "tencent-" + UUID.randomUUID(), "Tencent SMS fixture", MessageChannel.SMS, MessageType.TRANSACTIONAL,
                "zh-HK", 1, null, "{{first}} {{second}}", templateId, """
                {"first":{"type":"string","required":true},"second":{"type":"string","required":true}}
                """, config(route)));
        return notifications.publishTemplate(new PublishMessageTemplateCommand(user, MetadataScope.TENANT, draft.id())).templateCode();
    }

    private MessageDelivery admit(long appId, String template) {
        return admit(appId, template, List.of(PHONE)).getFirst();
    }

    private List<MessageDelivery> admit(long appId, String template, List<String> phones) {
        var recipients = phones.stream().map(phone -> Map.of("recipientType", "PHONE_NUMBER", "recipientId", phone,
                "channels", List.of("SMS"))).toList();
        return notifications.sendManual(new SendManualNotificationCommand(actor(appId), MessageType.TRANSACTIONAL, "fixture",
                "fixture-native-sms", Map.of("first", "first-value", "second", "second-value"),
                List.of(new TemplateBinding(MessageChannel.SMS, template, true)),
                List.of(new RecipientStrategyBinding("FIXED_RECIPIENTS", List.of(MessageChannel.SMS), true, Map.of(
                        "recipients", recipients))), UUID.randomUUID().toString(), 0)).deliveries();
    }

    private SecurityContext actor(long appId) {
        return PersistentMessagingAcceptanceFixture.authority(jdbc, appId);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Controlled {
        @Bean
        @Primary
        TencentSmsManagement.TargetPolicy controlledTencentSmsTargetPolicy() {
            return origin -> {
                if (!origin.equals(ENDPOINT.origin)) throw new IllegalArgumentException("TENCENT_SMS_TARGET_INVALID");
            };
        }

        @Bean
        SdkTencentCloudSmsGateway controlledTencentSdk(ManagedTencentSmsCredentials credentials, Clock clock) {
            return new SdkTencentCloudSmsGateway(credentials, clock, Duration.ofSeconds(6), ENDPOINT.transport);
        }

        @Bean("tencentCloudSmsSender")
        SmsSender tencentCloudSmsSender(TencentCloudSmsProperties properties, ManagedTencentSmsCredentials credentials, Clock clock,
                List<SmsRecipientResolverPort> recipientResolvers) {
            var gateway = new SwitchingTencentCloudSmsGateway(properties, credentials, clock, Duration.ofSeconds(6), ENDPOINT.transport);
            return new TencentCloudSmsSender(new TencentCloudSmsMessageChannelPort(properties, gateway, recipientResolvers));
        }

        @Bean
        SmsSender anotherSmsSender() {
            return new SmsSender() {
                @Override public String providerCode() { return "other-fixture-sms"; }
                @Override public String providerRoute() { return "OTHER_SMS"; }
                @Override public int order() { return 400; }
                @Override public boolean supports(SmsSenderContext context) { return true; }
                @Override public SendMessageResult send(SmsSenderContext context) {
                    FALLBACK.incrementAndGet();
                    return new SendMessageResult(true, "other-serial", "Ok", null, null);
                }
            };
        }
    }

    private static Endpoint endpoint() {
        try {
            return new Endpoint();
        } catch (Exception failure) {
            throw new IllegalStateException("Controlled SMS TLS fixture failed to initialize", failure);
        }
    }

    private record Wire(String authorization, String token, String region, String body) { }

    private static final class Endpoint implements AutoCloseable {
        private static final String HOST = "sms.app-fixture.test";
        private final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of(HOST));
        private final HttpsServer server;
        private final URI origin;
        private final OkHttpClient transport;
        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicBoolean dropReply = new AtomicBoolean();
        private final AtomicReference<Runnable> beforeWire = new AtomicReference<>(() -> { });
        private final AtomicReference<Runnable> beforeReply = new AtomicReference<>(() -> { });
        private final BlockingQueue<Wire> requests = new LinkedBlockingQueue<>();

        private Endpoint() throws Exception {
            var keys = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(identity.keyStorePath())) {
                keys.load(input, ControlledHttpsIdentity.PASSWORD.toCharArray());
            }
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(keys);
            transport = new OkHttpClient.Builder().dns(host -> {
                if (!HOST.equals(host)) throw new UnknownHostException(host);
                return List.of(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
            }).sslSocketFactory(identity.sslContext().getSocketFactory(), (X509TrustManager) trust.getTrustManagers()[0])
                    .addNetworkInterceptor(chain -> {
                        beforeWire.getAndSet(() -> { }).run();
                        return chain.proceed(chain.request());
                    }).build();
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));
            origin = URI.create("https://" + HOST + ":" + server.getAddress().getPort());
            server.createContext("/", exchange -> {
                calls.incrementAndGet();
                var headers = exchange.getRequestHeaders();
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                requests.add(new Wire(headers.getFirst("Authorization"), headers.getFirst("X-TC-Token"),
                        headers.getFirst("X-TC-Region"), body));
                beforeReply.getAndSet(() -> { }).run();
                if (!dropReply.getAndSet(false)) {
                    byte[] response = """
                            {"Response":{"SendStatusSet":[{"SerialNo":"controlled-delivery","Code":"Ok","PhoneNumber":"+85250000017"}],
                              "RequestId":"controlled-request"}}
                            """.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, response.length);
                    exchange.getResponseBody().write(response);
                }
                exchange.close();
            });
            server.start();
        }

        @Override
        public void close() {
            server.stop(0);
            transport.connectionPool().evictAll();
            transport.dispatcher().executorService().shutdown();
            identity.close();
        }
    }
}
