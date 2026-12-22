package io.saasforge.app.db;

import io.saasforge.event.model.EventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.notification.application.CreateNotificationFromTriggerCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationTriggerResult;
import io.saasforge.notification.application.NotificationTriggerStatus;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.payment.domain.PaymentSucceeded;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "saasforge.messaging.enabled=false"
})
@Testcontainers(disabledWithoutDocker = true)
class NotificationAfterCommitIntegrationTest {

    private static final Long TENANT_ID = 1L;
    private static final Long MAINTAINER_ID = 995021L;
    private static final Long VERIFICATION_CHALLENGE_ID = 995013L;
    private static final Long COMMITTED_PAYMENT_ID = 995003L;
    private static final Long ROLLED_BACK_PAYMENT_ID = 995004L;
    private static final String TEMPLATE_CODE = "payment-success-inbox-test";
    private static final String VERIFICATION_TEMPLATE_CODE = "verification-sms-current-transaction-test";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private io.saasforge.security.AppContextResolver appContextResolver;

    @Autowired
    private EventPublisher eventPublisher;

    @Autowired
    private io.saasforge.messaging.core.config.service.MessagingConnectionService messagingConnections;
    @Autowired
    private io.saasforge.messaging.core.config.service.MessagingBindingService messagingBindings;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private NotificationApplicationService notificationApplicationService;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("saasforge.notification.sms.aliyun-wrapper.enabled", () -> "false");
    }

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("fileParseCandidateReadyNotificationListener")
    private io.saasforge.event.listener.DomainEventListener fileParseNotificationListener;

    @Autowired
    private io.saasforge.notification.adapter.messaging.NotificationEventListener regularNotificationListener;

    @Test
    void fileParseMqNotificationReplayUsesActualGovernedServiceAndCreatesOneDurableRequest() {
        publishRule(maintainerContext(), "file-parse-notice-test", "file-parsing.candidate-ready",
                io.saasforge.notification.domain.MessageChannel.INBOX, TEMPLATE_CODE, paymentRecipients(), 0);
        var app = appContextResolver.requireAppContext(1L);
        var envelope = new io.saasforge.event.model.EventEnvelope("file-parse-notify-1", "file-parsing.candidate-ready", 1,
                "file-parse-request", "995101", java.time.Instant.now(), Map.of("requestId", "995101", "resultId", "995102",
                "candidateItemId", "995103", "resultDigest", "a".repeat(64), "status", "CANDIDATE_READY", "occurredAt", java.time.Instant.now().toString(),
                "executionReference", "async-job:995104"), new io.saasforge.event.model.StandardEventContext(1L, app, "trace-file-parse-notify").toEventContext().values());
        regularNotificationListener.onEvent(envelope);
        assertThat(count("select count(*) from message_request where source_event_id='file-parse-notify-1'")).isZero();
        fileParseNotificationListener.onEvent(envelope);
        fileParseNotificationListener.onEvent(envelope);
        assertThat(count("select count(*) from message_request where source_event_id='file-parse-notify-1'")).isEqualTo(1);
        assertThat(count("select count(*) from message_delivery d join message_request r on r.id=d.request_id where r.source_event_id='file-parse-notify-1'")).isEqualTo(1);
        assertThat(jdbcTemplate.queryForMap("select source_app_id, tenant_id from message_request where source_event_id='file-parse-notify-1'"))
                .containsEntry("source_app_id", 1L).containsEntry("tenant_id", 1L);
    }

    @Test
    void fileParseRequiredIntentsCommitWhileBrokerDispatchIsDisabled() {
        var app = appContextResolver.requireAppContext(1L);
        var fact = new io.saasforge.fileparsing.core.delivery.FileParseCompletionFact(
                new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(1L, 1L, 995201L),
                io.saasforge.fileparsing.core.delivery.FileParseCompletionFact.Kind.CANDIDATE_READY,
                995202L, 995203L, null, "a".repeat(64), "CANDIDATE_READY", java.time.Instant.now(),
                "async-job:995204", "trace-disabled-broker");
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).execute(status -> eventPublisher.publishRequired(
                new io.saasforge.fileparsing.core.delivery.FileParseCompletionEvent(fact),
                new io.saasforge.event.model.StandardEventContext(1L, app, "trace-disabled-broker").toEventContext())))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThat(jdbcTemplate.queryForObject("select count(*) from messaging_outbox_message where headers_payload->>'aggregateId'='995201'",Long.class)).isZero();
        var owner=io.saasforge.metadata.MetadataOwner.app(1L);
        var maintainer = maintainerContext();
        var connection=messagingConnections.create(maintainer,owner,"required-intents","Required intents",
                new io.saasforge.messaging.core.config.KafkaConnectionSettings(List.of("unused:9092"),"PLAINTEXT","NONE",Duration.ofSeconds(3)),
                io.saasforge.messaging.core.config.CredentialUpdate.clear());
        var cr=messagingConnections.revisions(maintainer,owner,connection.id(),1,1).items().getFirst();
        messagingConnections.activate(maintainer,owner,connection.id(),connection.versionNo(),cr.id());
        var binding=messagingBindings.create(maintainer,owner,"required-intents","Required intents","domain-event",
                new io.saasforge.messaging.core.config.ConnectionRevisionReference(owner,cr.id()),
                new io.saasforge.messaging.core.config.TopicDestination("required-intents",null,null),io.saasforge.messaging.core.MessagePublishMode.RELIABLE_OUTBOX);
        var br=messagingBindings.revisions(maintainer,owner,binding.id(),1,1).items().getFirst();
        binding=messagingBindings.activate(maintainer,owner,binding.id(),binding.versionNo(),br.id());
        messagingBindings.setDefault(maintainer,owner,binding.id(),binding.versionNo());
        var envelope = new TransactionTemplate(transactionManager).execute(status -> eventPublisher.publishRequired(
                new io.saasforge.fileparsing.core.delivery.FileParseCompletionEvent(fact),
                new io.saasforge.event.model.StandardEventContext(1L, app, "trace-disabled-broker").toEventContext()));
        assertThat(jdbcTemplate.queryForObject("select count(*) from messaging_outbox_message where tenant_id=1 and source_app_id=1 and headers_payload->>'aggregateId'='995201'", Long.class))
                .isEqualTo(2L);
        assertThat(count("select count(*) from message_request where source_event_id='" + envelope.eventId() + "'")).isZero();
    }

    @BeforeEach
    void setUpNotificationRoute() {
        io.saasforge.app.testsupport.OwnedMetadataFixtureReset.reset(jdbcTemplate, POSTGRES,
                io.saasforge.app.testsupport.OwnedMetadataFixtureReset.Family.NOTIFICATION);
        jdbcTemplate.update("delete from async_job");
        jdbcTemplate.execute("truncate audit_log");
        jdbcTemplate.update("delete from verification_challenge");
        jdbcTemplate.update("""
                insert into sys_user(id,user_type,username,display_name,status,created_at,updated_at,
                    created_by_type,created_by_id,created_execution_reference,updated_by_type,updated_by_id,updated_execution_reference)
                values(?,'INTERNAL','notification-aftercommit-fixture','Registered notification fixture','ACTIVE',now(),now(),
                    'SYSTEM',null,'fixture:notification-aftercommit','SYSTEM',null,'fixture:notification-aftercommit')
                on conflict(id) do nothing
                """, MAINTAINER_ID);
        var maintainer = maintainerContext();
        var template = notificationApplicationService.createTemplate(new io.saasforge.notification.application.CreateMessageTemplateCommand(
                maintainer, io.saasforge.metadata.MetadataScope.TENANT, TEMPLATE_CODE, "Payment success integration test",
                io.saasforge.notification.domain.MessageChannel.INBOX, io.saasforge.notification.domain.MessageType.TRANSACTIONAL,
                "en-HK", 1, "Payment received", "Your test payment was received.", null, "{}", "{}"));
        notificationApplicationService.publishTemplate(new io.saasforge.notification.application.PublishMessageTemplateCommand(
                maintainer, io.saasforge.metadata.MetadataScope.TENANT, template.id()));
        publishRule(maintainer, TEMPLATE_CODE, PaymentSucceeded.EVENT_TYPE,
                io.saasforge.notification.domain.MessageChannel.INBOX, TEMPLATE_CODE, paymentRecipients(), 0);
    }

    private SecurityContext maintainerContext() {
        var tenant = jdbcTemplate.queryForMap("select tenant_code,tenant_type,tenant_name from sys_tenant where id=?", TENANT_ID);
        var actor = jdbcTemplate.queryForMap("select display_name,user_type from sys_user where id=? and status='ACTIVE'", MAINTAINER_ID);
        return new SecurityContext(new TenantContext(TENANT_ID, tenant.get("tenant_code").toString(), tenant.get("tenant_type").toString(),
                tenant.get("tenant_name").toString(), 0L), appContextResolver.requireAppContext(1L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, MAINTAINER_ID,
                        actor.get("display_name").toString(), actor.get("user_type").toString()),
                java.util.Set.of(io.saasforge.security.SecurityRoles.SUPER_ADMIN),
                java.util.Set.of("notification:message:manage", "notification:message:read"),
                List.of(new io.saasforge.security.SecurityDataScope("notification:message", io.saasforge.security.DataScopeType.ALL, null)),
                "trace-notification-route-fixture");
    }

    private static List<io.saasforge.notification.application.recipient.RecipientStrategyBinding> paymentRecipients() {
        return List.of(new io.saasforge.notification.application.recipient.RecipientStrategyBinding("FIXED_RECIPIENTS",
                List.of(io.saasforge.notification.domain.MessageChannel.INBOX), true,
                Map.of("recipients", List.of(Map.of("recipientType", "CUSTOMER", "recipientId", "test-customer", "channels", List.of("INBOX"))))));
    }

    private void publishRule(SecurityContext maintainer, String code, String eventType,
            io.saasforge.notification.domain.MessageChannel channel, String templateCode,
            List<io.saasforge.notification.application.recipient.RecipientStrategyBinding> recipients, int priority) {
        var rule = notificationApplicationService.createEventRule(new io.saasforge.notification.application.CreateMessageEventRuleCommand(
                maintainer, io.saasforge.metadata.MetadataScope.TENANT, code, code, MessageTriggerKey.event(eventType, 1),
                null, null, List.of(new io.saasforge.notification.application.TemplateBinding(channel, templateCode, true)),
                recipients, List.of(), priority, 0, null));
        var head = notificationApplicationService.eventRulePublication(maintainer, rule);
        notificationApplicationService.publishEventRule(maintainer, rule.id(), rule.tenantId(), head.draftRevisionId(), head.draftRevisionId().toString());
    }

    private void configureVerificationSmsRoute() {
        var maintainer = maintainerContext();
        var template = notificationApplicationService.createTemplate(new io.saasforge.notification.application.CreateMessageTemplateCommand(
                maintainer, io.saasforge.metadata.MetadataScope.TENANT, VERIFICATION_TEMPLATE_CODE, "Verification SMS current transaction test",
                io.saasforge.notification.domain.MessageChannel.SMS, io.saasforge.notification.domain.MessageType.SECURITY,
                "zh-HK", 1, null, "验证码 {{code}}", "SMS_TEST_001", "{\"code\":{\"type\":\"string\",\"required\":true}}",
                "{\"providerParameterKeys\":[\"code\"],\"signName\":\"测试签名\"}"));
        notificationApplicationService.publishTemplate(new io.saasforge.notification.application.PublishMessageTemplateCommand(
                maintainer, io.saasforge.metadata.MetadataScope.TENANT, template.id()));
        publishRule(maintainer, VERIFICATION_TEMPLATE_CODE, "verification.sms-code-requested", io.saasforge.notification.domain.MessageChannel.SMS,
                VERIFICATION_TEMPLATE_CODE, List.of(new io.saasforge.notification.application.recipient.RecipientStrategyBinding(
                        "VERIFICATION_CHALLENGE_RECIPIENT", List.of(io.saasforge.notification.domain.MessageChannel.SMS), true, Map.of())), 100);
    }

    @Test
    void currentTransactionTriggerResolvesUncommittedVerificationChallengeRecipient() {
        configureVerificationSmsRoute();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.update("""
                    insert into verification_challenge (
                        id, tenant_id, source_app_id, grant_id, channel, purpose, subject_type, subject_id,
                        biz_type, biz_id, recipient_address, recipient_normalized, recipient_hash, recipient_mask,
                        code_hash, status, expires_at, send_count, attempt_count, last_sent_at, trace_id,
                        created_at, updated_at, version_no
                    ) values (
                        ?, ?, 1, null, 'SMS', 'SERVICE_REQUEST', 'GRANT', 'grant-1',
                        'channel_onboarding_application', null, '+8617372240519', '+8617372240519',
                        'phone-hash-current-tx', '+86****0519', 'code-hash-current-tx', 'PENDING',
                        now() + interval '5 minutes', 1, 0, now(), 'trace-current-transaction',
                        now(), now(), 0
                    )
                    """, VERIFICATION_CHALLENGE_ID, TENANT_ID);

            NotificationTriggerResult result = notificationApplicationService.createFromTriggerInCurrentTransaction(
                    new CreateNotificationFromTriggerCommand(
                            systemContext(),
                            VERIFICATION_CHALLENGE_ID + ":1",
                            MessageTriggerKey.event("verification.sms-code-requested", 1),
                            "channel_onboarding_application",
                            String.valueOf(VERIFICATION_CHALLENGE_ID),
                            Map.of("code", "123456")
                    )
            );

            assertThat(result.status()).isEqualTo(NotificationTriggerStatus.CREATED);
            assertThat(result.requestResult().deliveries()).singleElement()
                    .satisfies(delivery -> assertThat(delivery.channel().name()).isEqualTo("SMS"));
            Map<String, Object> recipientSnapshot = jdbcTemplate.queryForMap("""
                    select recipient_snapshot #>> '{recipients,0,recipientId}' as recipient_id,
                           recipient_snapshot #>> '{strategies,0,status}' as strategy_status
                    from message_request
                    where tenant_id = ? and idempotency_key = ?
                    """, TENANT_ID,
                    "verification.sms-code-requested:" + VERIFICATION_CHALLENGE_ID + ":1");
            assertThat(recipientSnapshot)
                    .containsEntry("recipient_id", String.valueOf(VERIFICATION_CHALLENGE_ID))
                    .containsEntry("strategy_status", "RESOLVED");
        });
    }

    @Test
    void committedOuterTransactionDurablyCreatesNotificationAndRunsItsAsyncJob() {
        publishInOuterTransaction(COMMITTED_PAYMENT_ID, false);

        awaitCondition(Duration.ofSeconds(10), () ->
                requestCount(COMMITTED_PAYMENT_ID) == 1
                        && deliveryCount(COMMITTED_PAYMENT_ID) == 1
                        && asyncJobCount(COMMITTED_PAYMENT_ID) == 1
                        && completedAsyncJobCount(COMMITTED_PAYMENT_ID) == 1
                        && sentDeliveryCount(COMMITTED_PAYMENT_ID) == 1
                        && inboxCount(COMMITTED_PAYMENT_ID) == 1
        );

        assertThat(requestCount(COMMITTED_PAYMENT_ID)).isOne();
        assertThat(deliveryCount(COMMITTED_PAYMENT_ID)).isOne();
        assertThat(asyncJobCount(COMMITTED_PAYMENT_ID)).isOne();
        assertThat(completedAsyncJobCount(COMMITTED_PAYMENT_ID)).isOne();
        assertThat(sentDeliveryCount(COMMITTED_PAYMENT_ID)).isOne();
        assertThat(inboxCount(COMMITTED_PAYMENT_ID)).isOne();
    }

    @Test
    void rolledBackOuterTransactionCreatesNoNotificationOrAsyncJob() {
        publishInOuterTransaction(ROLLED_BACK_PAYMENT_ID, true);

        assertThat(requestCount(ROLLED_BACK_PAYMENT_ID)).isZero();
        assertThat(deliveryCount(ROLLED_BACK_PAYMENT_ID)).isZero();
        assertThat(asyncJobCount(ROLLED_BACK_PAYMENT_ID)).isZero();
        assertThat(inboxCount(ROLLED_BACK_PAYMENT_ID)).isZero();
    }

    @Test
    void concurrentTriggerReplayReturnsCreatedAndDuplicateWithoutExtraRows() throws Exception {
        String triggerId = "concurrent-trigger-replay";
        CreateNotificationFromTriggerCommand command = new CreateNotificationFromTriggerCommand(
                systemContext(),
                triggerId,
                MessageTriggerKey.event(PaymentSucceeded.EVENT_TYPE, 1),
                "test_payment",
                "concurrent-payment",
                Map.of()
        );
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<NotificationTriggerResult> first = executor.submit(() -> invokeTogether(command, ready, start));
            Future<NotificationTriggerResult> second = executor.submit(() -> invokeTogether(command, ready, start));
            ready.await();
            start.countDown();

            assertThat(List.of(first.get().status(), second.get().status()))
                    .containsExactlyInAnyOrder(NotificationTriggerStatus.CREATED, NotificationTriggerStatus.DUPLICATE);
        }

        assertThat(count("select count(*) from message_request where tenant_id = ? and idempotency_key = ?",
                TENANT_ID, PaymentSucceeded.EVENT_TYPE + ":" + triggerId)).isOne();
        assertThat(count("""
                select count(*) from message_delivery d
                join message_request r on r.id = d.request_id
                where r.tenant_id = ? and r.idempotency_key = ?
                """, TENANT_ID, PaymentSucceeded.EVENT_TYPE + ":" + triggerId)).isOne();
    }

    private NotificationTriggerResult invokeTogether(
            CreateNotificationFromTriggerCommand command,
            CountDownLatch ready,
            CountDownLatch start
    ) throws InterruptedException {
        ready.countDown();
        start.await();
        return notificationApplicationService.createFromTrigger(command);
    }

    private SecurityContext systemContext() {
        return SecurityContext.systemExecution(
                new TenantContext(TENANT_ID, "integration", "INTERNAL", "Integration", 0),
                appContextResolver.requireAppContext(1L),
                "trace-notification-concurrency",
                "test-execution:notification-concurrency"
        );
    }

    private void publishInOuterTransaction(Long paymentId, boolean rollBack) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            eventPublisher.publish(paymentSucceeded(paymentId), new EventContext(systemContext().actorEventAttributes()));
            if (rollBack) {
                status.setRollbackOnly();
            }
        });
    }

    private static PaymentSucceeded paymentSucceeded(Long paymentId) {
        return new PaymentSucceeded(
                paymentId,
                "PAY-TEST-" + paymentId,
                "test_payment",
                String.valueOf(paymentId),
                new BigDecimal("100.00"),
                "HKD"
        );
    }

    private int requestCount(Long paymentId) {
        return count("select count(*) from message_request where tenant_id = ? and biz_id = ?",
                TENANT_ID, String.valueOf(paymentId));
    }

    private int deliveryCount(Long paymentId) {
        return count("""
                select count(*) from message_delivery d
                join message_request r on r.id = d.request_id
                where r.tenant_id = ? and r.biz_id = ?
                """, TENANT_ID, String.valueOf(paymentId));
    }

    private int sentDeliveryCount(Long paymentId) {
        return count("""
                select count(*) from message_delivery d
                join message_request r on r.id = d.request_id
                where r.tenant_id = ? and r.biz_id = ? and d.status = 'SENT'
                """, TENANT_ID, String.valueOf(paymentId));
    }

    private int asyncJobCount(Long paymentId) {
        return count("""
                select count(*) from async_job j
                join message_delivery d on d.id = cast(j.biz_id as bigint)
                join message_request r on r.id = d.request_id
                where r.tenant_id = ? and r.biz_id = ? and j.biz_type = 'message_delivery'
                """, TENANT_ID, String.valueOf(paymentId));
    }

    private int completedAsyncJobCount(Long paymentId) {
        return count("""
                select count(*) from async_job j
                join message_delivery d on d.id = cast(j.biz_id as bigint)
                join message_request r on r.id = d.request_id
                where r.tenant_id = ? and r.biz_id = ? and j.biz_type = 'message_delivery'
                    and j.status = 'SUCCEEDED'
                """, TENANT_ID, String.valueOf(paymentId));
    }

    private int inboxCount(Long paymentId) {
        return count("""
                select count(*) from inbox_message i
                join message_delivery d on d.id = i.delivery_id
                join message_request r on r.id = d.request_id
                where r.tenant_id = ? and r.biz_id = ?
                """, TENANT_ID, String.valueOf(paymentId));
    }

    private int count(String sql, Object... arguments) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class, arguments);
        return value == null ? 0 : value;
    }

    private static void awaitCondition(Duration timeout, BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(Duration.ofMillis(25).toNanos());
        }
    }
}
