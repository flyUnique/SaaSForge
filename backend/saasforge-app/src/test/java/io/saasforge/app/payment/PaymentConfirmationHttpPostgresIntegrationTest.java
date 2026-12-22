package io.saasforge.app.payment;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.publisher.DefaultEventPublisher;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.payment.application.ClosePaymentCommand;
import io.saasforge.payment.application.ConfirmManualPaymentCommand;
import io.saasforge.payment.application.CreatePaymentCommand;
import io.saasforge.payment.application.PaymentApplicationService;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.application.PaymentView;
import io.saasforge.payment.application.ReconcilePaymentCommand;
import io.saasforge.payment.application.StartPaymentAttemptCommand;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.domain.PaymentStatus;
import io.saasforge.payment.port.PaymentChannelCloseRequest;
import io.saasforge.payment.port.PaymentChannelLaunch;
import io.saasforge.payment.port.PaymentChannelPort;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.payment.port.PaymentChannelStartRequest;
import io.saasforge.payment.port.PaymentChannelStartResult;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.PaymentTransactionSnapshot;
import io.saasforge.payment.port.VerifiedPaymentNotification;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestContextManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Real servlet HTTP, production auto-configuration/transactions/MyBatis/event runtime and current Flyway baseline.
 * Only the external WeChat channel is replaced by an explicitly controlled, test-only HMAC adapter.
 * Payment creation and management have no production REST API; those operations use the real Spring service bean.
 */
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.ai.enabled=false", "saasforge.ocr.enabled=false", "saasforge.sandbox.enabled=false",
                "saasforge.payment.wechat.enabled=false", "saasforge.payment.manual.enabled=true",
                "saasforge.payment.manual.transfer-instructions=Controlled local manual-transfer validation",
                "saasforge.scheduled-task.bootstrap-enabled=false", "spring.main.keep-alive=false",
                "logging.file.name=/tmp/saasforge-payment-live-app.log"
        })
@Import(PaymentConfirmationHttpPostgresIntegrationTest.ControlledConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class PaymentConfirmationHttpPostgresIntegrationTest {
    private static final BigDecimal AMOUNT = new BigDecimal("128.00");
    private static final String RESOURCE = "saasforge-payment-live-" + UUID.randomUUID();
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("saasforge_payment_live")
            .withCreateContainerCmdModifier(command -> command.withName(RESOURCE));

    @LocalServerPort private int port;
    @Autowired private PaymentApplicationService service;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private EventPublisher publisher;
    @Autowired private ControlledWechatChannel channel;
    @Autowired private CommittedPaymentProbe probe;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.hikari.pool-name", () -> "saasforge-payment-live-pool");
        registry.add("saasforge.auth.token-secret", () -> UUID.randomUUID() + UUID.randomUUID().toString());
    }

    @AfterAll
    static void closeBeforeContainer(@Autowired ConfigurableApplicationContext context) {
        assertThat(POSTGRES.isRunning()).isTrue();
        new TestContextManager(PaymentConfirmationHttpPostgresIntegrationTest.class).getTestContext()
                .markApplicationContextDirty(DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
    }

    @BeforeEach
    void reset() throws Exception {
        PlatformSchemaFixture.seedScope(dataSource, 92001L, 93001L);
        PlatformSchemaFixture.seedScope(dataSource, 92002L, 93001L);
        PlatformSchemaFixture.seedScope(dataSource, 92001L, 93002L);
        jdbc.execute("truncate payment_callback_record, payment_attempt, payment cascade");
        jdbc.execute("create table if not exists payment_live_failure (table_name text primary key)");
        jdbc.execute("truncate payment_live_failure");
        jdbc.execute("""
                create or replace function payment_live_reject_success() returns trigger language plpgsql as $$
                begin
                    if new.status = 'SUCCEEDED' and exists (
                        select 1 from payment_live_failure where table_name = TG_TABLE_NAME
                    ) then raise exception 'controlled payment live persistence failure'; end if;
                    return new;
                end $$
                """);
        for (String table : List.of("payment", "payment_attempt")) {
            jdbc.execute("drop trigger if exists payment_live_failure on " + table);
            jdbc.execute("create trigger payment_live_failure before update on " + table
                    + " for each row execute function payment_live_reject_success()");
        }
        channel.reset();
        probe.observed.clear();
        probe.failedObservations.clear();
    }

    @Test
    void fullApplicationCreatesStartsConfirmsAndReplaysThroughRealHttp() throws Exception {
        assertThat(AopUtils.isAopProxy(service)).isTrue();
        assertThat(publisher).isInstanceOf(DefaultEventPublisher.class);
        assertThat(port).isPositive().isNotEqualTo(19080);
        assertThat(jdbc.queryForObject("""
                select count(*) from flyway_schema_history where success and version <= '20261117102501'
                """, Long.class)).isEqualTo(2);
        PaymentView created = create(92001L, 93001L, "lifecycle");
        assertThat(create(92001L, 93001L, "lifecycle").paymentId()).isEqualTo(created.paymentId());
        assertThat(create(92001L, 93001L, "lifecycle").idempotent()).isTrue();
        PaymentFixture fixture = start(created, 92001L, 93001L, PaymentChannel.WECHAT_JSAPI);
        assertSuccess(callback(fixture, "event-lifecycle"));
        assertSuccess(callback(fixture, "event-lifecycle"));
        assertCommitted(fixture, 1, 1);
        assertThat(probe.failedObservations).isEmpty();
        assertThat(probe.observed.getFirst().context()).containsEntry("tenantId", "93001")
                .containsEntry("sourceAppId", "92001").containsEntry("sourceAppCode", "app-92001");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "com.wechat.pay.java.core.auth.WechatPay2Credential",
            "com.wechat.pay.java.core.auth.WechatPay2Validator",
            "com.wechat.pay.java.core.cipher.AbstractVerifier",
            "com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension"
    })
    void sdkSigningDiagnosticsAreBlockedWithExplicitDebug(String loggerName) {
        var logger = (Logger) LoggerFactory.getLogger(loggerName);
        Level previousLevel = logger.getLevel();
        try {
            logger.setLevel(Level.DEBUG);
            assertThat(logger.isDebugEnabled()).isFalse();
        } finally {
            logger.setLevel(previousLevel);
        }
    }

    @Test
    void malformedUtf8IsRejectedBeforeTheChannelVerifier() throws Exception {
        PaymentFixture fixture = fixture("invalid-utf8");
        var request = HttpRequest.newBuilder(callbackUri());
        channel.headers("synthetic-control").forEach(request::header);
        var response = http.send(request.POST(HttpRequest.BodyPublishers.ofByteArray(new byte[] {(byte) 0xc3})).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(channel.verificationCalls).hasValue(0);
        assertPending(fixture);
    }

    @Test
    void manualTransferUsesProductionAdapterAndConfirmsOnlyOnce() {
        PaymentFixture fixture = start(create(92001L, 93001L, "manual"), 92001L, 93001L,
                PaymentChannel.MANUAL_TRANSFER);
        ConfirmManualPaymentCommand command = new ConfirmManualPaymentCommand(92001L, 93001L,
                fixture.paymentId(), fixture.attemptId(), "controlled-manual-proof");
        assertThat(service.confirmManual(command).status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(service.confirmManual(command).status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertCommitted(fixture, 1, 1);
    }

    @Test
    void callbackRejectsMissingInvalidSignatureAndMismatchedAmountBeforeMutation() throws Exception {
        PaymentFixture fixture = fixture("reject");
        String body = channel.body(fixture, "event-reject", AMOUNT);
        HttpResponse<String> missing = http.send(HttpRequest.newBuilder(callbackUri()).POST(
                HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(missing.statusCode()).isEqualTo(400);
        assertThat(missing.body()).contains("PAYMENT_NOTIFICATION_HEADER_MISSING");
        HttpResponse<String> invalid = post(body, "invalid-signature");
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(invalid.body()).contains("PAYMENT_NOTIFICATION_INVALID");
        String wrongAmount = channel.body(fixture, "event-reject", new BigDecimal("129.00"));
        HttpResponse<String> mismatch = post(wrongAmount, channel.signature(wrongAmount));
        assertThat(mismatch.statusCode()).isEqualTo(400);
        assertThat(mismatch.body()).contains("PAYMENT_NOTIFICATION_AMOUNT_MISMATCH");
        assertPending(fixture);
    }

    @ParameterizedTest
    @CsvSource({"callback,payment", "callback,payment_attempt", "reconcile,payment", "reconcile,payment_attempt",
            "close,payment", "close,payment_attempt"})
    void persistenceFailureRollsBackWholeConfirmationAndSameEventCanReplay(String entry, String table)
            throws Exception {
        PaymentFixture fixture = fixture(entry + "-" + table);
        jdbc.update("insert into payment_live_failure values (?)", table);
        if (entry.equals("callback")) {
            assertThat(callback(fixture, "event-replay").statusCode()).isEqualTo(500);
        } else {
            assertThatThrownBy(() -> complete(fixture, entry))
                    .hasStackTraceContaining("controlled payment live persistence failure");
        }
        assertPending(fixture);
        jdbc.execute("truncate payment_live_failure");
        if (entry.equals("callback")) {
            assertSuccess(callback(fixture, "event-replay"));
            assertSuccess(callback(fixture, "event-replay"));
        } else {
            assertThat(complete(fixture, entry).status()).isEqualTo(PaymentStatus.SUCCEEDED);
            assertThat(service.reconcile(reconcile(fixture)).status()).isEqualTo(PaymentStatus.SUCCEEDED);
        }
        assertCommitted(fixture, 1, 1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void callbackAndReconcileRaceSerializesPaymentAndEmitsOnce(boolean sameProviderEvent) throws Exception {
        for (int round = 0; round < 5; round++) {
            PaymentFixture fixture = fixture("race-" + sameProviderEvent + "-" + round);
            channel.barrier = new CyclicBarrier(2);
            String event = sameProviderEvent ? queryEvent(fixture) : "callback-race-" + round;
            try (var executor = Executors.newFixedThreadPool(2)) {
                var callback = executor.submit(() -> callback(fixture, event));
                var reconciliation = executor.submit(() -> service.reconcile(reconcile(fixture)));
                assertSuccess(callback.get(20, TimeUnit.SECONDS));
                assertThat(reconciliation.get(20, TimeUnit.SECONDS).status()).isEqualTo(PaymentStatus.SUCCEEDED);
            } finally {
                channel.barrier = null;
            }
            assertCommitted(fixture, sameProviderEvent ? 1 : 2, 1);
            assertThat(jdbc.queryForObject("select version_no from payment where id=?", Long.class,
                    fixture.paymentId())).isOne();
            assertThat(jdbc.queryForObject("select version_no from payment_attempt where id=?", Long.class,
                    fixture.attemptId())).isEqualTo(2);
        }
        assertThat(probe.observed).hasSize(5);
        assertThat(probe.failedObservations).isEmpty();
    }

    @Test
    void closeFindsProviderAlreadyPaidAndCommitsConfirmation() {
        PaymentFixture fixture = fixture("close-paid");
        assertThat(service.close(new ClosePaymentCommand(92001L, 93001L, fixture.paymentId())).status())
                .isEqualTo(PaymentStatus.SUCCEEDED);
        assertCommitted(fixture, 1, 1);
        assertThat(channel.closeCalls).containsExactly(fixture.merchantTradeNo());
    }

    @Test
    void twoAppsAndTenantsKeepIdempotencyAndConfirmationIsolated() throws Exception {
        PaymentFixture first = start(create(92001L, 93001L, "same-key"), 92001L, 93001L,
                PaymentChannel.WECHAT_JSAPI);
        PaymentFixture secondApp = start(create(92002L, 93001L, "same-key"), 92002L, 93001L,
                PaymentChannel.WECHAT_JSAPI);
        PaymentFixture secondTenant = start(create(92001L, 93002L, "same-key"), 92001L, 93002L,
                PaymentChannel.WECHAT_JSAPI);
        assertThat(List.of(first.paymentId(), secondApp.paymentId(), secondTenant.paymentId())).doesNotHaveDuplicates();
        assertThatThrownBy(() -> service.reconcile(new ReconcilePaymentCommand(93001L, 92002L,
                first.paymentId(), first.attemptId()))).isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode()).isEqualTo("PAYMENT_NOT_FOUND");
        assertThatThrownBy(() -> service.reconcile(new ReconcilePaymentCommand(93002L, 92001L,
                first.paymentId(), first.attemptId()))).isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode()).isEqualTo("PAYMENT_NOT_FOUND");
        assertThatThrownBy(() -> service.close(new ClosePaymentCommand(92002L, 93001L, first.paymentId())))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode()).isEqualTo("PAYMENT_NOT_FOUND");
        assertThatThrownBy(() -> service.start(new StartPaymentAttemptCommand(92001L, 93002L,
                first.paymentId(), PaymentChannel.WECHAT_JSAPI, "controlled", "isolation", null)))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode()).isEqualTo("PAYMENT_NOT_FOUND");
        assertPending(first);
        assertSuccess(callback(first, "event-first"));
        assertThat(status("payment", secondApp.paymentId())).isEqualTo("PENDING");
        assertThat(status("payment", secondTenant.paymentId())).isEqualTo("PENDING");
        assertSuccess(callback(secondApp, "event-second-app"));
        assertSuccess(callback(secondTenant, "event-second-tenant"));
        assertCommitted(first, 1, 1);
        assertCommitted(secondApp, 1, 1);
        assertCommitted(secondTenant, 1, 1);
        assertThat(probe.observed).extracting(event -> event.context().get("sourceAppId"))
                .containsExactly("92001", "92002", "92001");
        assertThat(probe.observed).extracting(event -> event.context().get("tenantId"))
                .containsExactly("93001", "93001", "93002");
    }

    @Test
    void callerRollbackDiscardsCallbackDedupeAndEventThenHttpReplayCommits() throws Exception {
        PaymentFixture fixture = fixture("caller-rollback");
        String body = channel.body(fixture, "event-caller-rollback", AMOUNT);
        new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
            service.handleNotification(PaymentChannel.WECHAT_JSAPI,
                    new PaymentNotificationRequest(channel.headers(body), body));
            assertThat(probe.observed).isEmpty();
            transaction.setRollbackOnly();
        });
        assertPending(fixture);
        assertSuccess(callback(fixture, "event-caller-rollback"));
        assertCommitted(fixture, 1, 1);
    }

    private PaymentView create(long app, long tenant, String key) {
        return service.create(new CreatePaymentCommand(app, tenant, "CONTROLLED_VALIDATION", key, AMOUNT,
                "HKD", Instant.now().plusSeconds(1800), "payment-live:" + key));
    }

    private PaymentFixture fixture(String key) {
        return start(create(92001L, 93001L, key), 92001L, 93001L, PaymentChannel.WECHAT_JSAPI);
    }

    private PaymentFixture start(PaymentView created, long app, long tenant, PaymentChannel paymentChannel) {
        PaymentChannelStartResult started = service.start(new StartPaymentAttemptCommand(app, tenant,
                created.paymentId(), paymentChannel, "controlled", "Local payment validation", null));
        String trade = jdbc.queryForObject("select merchant_trade_no from payment_attempt where id=?", String.class,
                started.attemptId());
        return new PaymentFixture(created.paymentId(), started.attemptId(), app, tenant, trade);
    }

    private PaymentView complete(PaymentFixture fixture, String entry) {
        return entry.equals("close")
                ? service.close(new ClosePaymentCommand(fixture.appId(), fixture.tenantId(), fixture.paymentId()))
                : service.reconcile(reconcile(fixture));
    }

    private static ReconcilePaymentCommand reconcile(PaymentFixture fixture) {
        return new ReconcilePaymentCommand(fixture.tenantId(), fixture.appId(), fixture.paymentId(), fixture.attemptId());
    }

    private URI callbackUri() {
        return URI.create("http://127.0.0.1:" + port + "/api/v1/payment/notifications/wechat");
    }

    private HttpResponse<String> callback(PaymentFixture fixture, String event) throws Exception {
        String body = channel.body(fixture, event, AMOUNT);
        return post(body, channel.signature(body));
    }

    private HttpResponse<String> post(String body, String signature) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(callbackUri()).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json");
        channel.headers(body).forEach((name, value) -> request.header(name,
                name.equals("Wechatpay-Signature") ? signature : value));
        return http.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void assertSuccess(HttpResponse<String> response) {
        assertThat(response.statusCode()).withFailMessage("Unexpected HTTP response: %s", response.body()).isEqualTo(200);
        assertThat(response.body()).contains("\"success\":true");
    }

    private String status(String table, long id) {
        return jdbc.queryForObject("select status from " + table + " where id=?", String.class, id);
    }

    private long callbacks(PaymentFixture fixture) {
        return jdbc.queryForObject("select count(*) from payment_callback_record where payment_id=?", Long.class,
                fixture.paymentId());
    }

    private void assertPending(PaymentFixture fixture) {
        assertThat(status("payment", fixture.paymentId())).isEqualTo("PENDING");
        assertThat(status("payment_attempt", fixture.attemptId())).isEqualTo("AWAITING_PAYMENT");
        assertThat(callbacks(fixture)).isZero();
        assertThat(probe.observed).isEmpty();
    }

    private void assertCommitted(PaymentFixture fixture, int callbackCount, int events) {
        assertThat(status("payment", fixture.paymentId())).isEqualTo("SUCCEEDED");
        assertThat(status("payment_attempt", fixture.attemptId())).isEqualTo("SUCCEEDED");
        assertThat(callbacks(fixture)).isEqualTo(callbackCount);
        assertThat(probe.observed.stream().filter(event -> event.aggregateId().equals(fixture.paymentId().toString())))
                .hasSize(events);
        assertThat(probe.failedObservations).isEmpty();
    }

    private static String queryEvent(PaymentFixture fixture) {
        return "QUERY:WECHAT_JSAPI:" + fixture.merchantTradeNo() + ":controlled-provider-" + fixture.attemptId();
    }

    private record PaymentFixture(Long paymentId, Long attemptId, Long appId, Long tenantId, String merchantTradeNo) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class ControlledConfiguration {
        @Bean ControlledWechatChannel controlledWechatChannel() { return new ControlledWechatChannel(); }
        @Bean CommittedPaymentProbe committedPaymentProbe(DataSource source) { return new CommittedPaymentProbe(source); }
    }

    private static final class CommittedPaymentProbe implements DomainEventListener {
        private final DataSource source;
        final List<EventEnvelope> observed = new CopyOnWriteArrayList<>();
        final List<String> failedObservations = new CopyOnWriteArrayList<>();

        private CommittedPaymentProbe(DataSource source) { this.source = source; }
        @Override public String listenerName() { return "payment-live-committed-probe"; }
        @Override public String eventType() { return "payment.succeeded"; }
        @Override public EventDispatchMode dispatchMode() { return EventDispatchMode.SYNC_AFTER_COMMIT; }
        @Override public void onEvent(EventEnvelope event) {
            // Deliberately bypass Spring connection binding: another PostgreSQL session must see all three writes.
            try (var connection = source.getConnection(); var statement = connection.prepareStatement("""
                    select p.status, a.status, (select count(*) from payment_callback_record c where c.payment_id=p.id)
                    from payment p join payment_attempt a on a.payment_id=p.id where p.id=?
                    """)) {
                statement.setLong(1, Long.parseLong(event.aggregateId()));
                try (var result = statement.executeQuery()) {
                    if (!result.next() || !result.getString(1).equals("SUCCEEDED")
                            || !result.getString(2).equals("SUCCEEDED") || result.getLong(3) < 1) {
                        failedObservations.add("listener did not observe committed payment/attempt/callback");
                    }
                }
            } catch (Exception exception) {
                failedObservations.add(exception.getClass().getSimpleName());
            }
            observed.add(event);
        }
    }

    /** No production bean override or endpoint: this adapter exists only in the test ApplicationContext. */
    private static final class ControlledWechatChannel implements PaymentChannelPort {
        private final byte[] secret = new byte[32];
        private final Map<String, PaymentChannelStartRequest> starts = new ConcurrentHashMap<>();
        final List<String> closeCalls = new CopyOnWriteArrayList<>();
        final AtomicInteger verificationCalls = new AtomicInteger();
        volatile CyclicBarrier barrier;
        ControlledWechatChannel() { new SecureRandom().nextBytes(secret); }
        void reset() { starts.clear(); closeCalls.clear(); verificationCalls.set(0); barrier = null; }
        @Override public PaymentChannel channel() { return PaymentChannel.WECHAT_JSAPI; }
        @Override public PaymentChannelStartResult start(PaymentChannelStartRequest request) {
            starts.put(request.merchantTradeNo(), request);
            return new PaymentChannelStartResult(PaymentAttemptStatus.AWAITING_PAYMENT, ControlledLaunch.INSTANCE);
        }
        @Override public PaymentTransactionSnapshot query(PaymentChannelQuery request) {
            awaitRace();
            PaymentChannelStartRequest start = starts.get(request.merchantTradeNo());
            return new PaymentTransactionSnapshot(channel(), request.merchantTradeNo(), "controlled-provider-" + start.attemptId(),
                    start.amount(), start.currency(), true);
        }
        @Override public void close(PaymentChannelCloseRequest request) {
            closeCalls.add(request.merchantTradeNo());
            throw PaymentException.notPending();
        }
        @Override public VerifiedPaymentNotification verifyAndParse(PaymentNotificationRequest request) {
            verificationCalls.incrementAndGet();
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            if (!MessageDigest.isEqual(signature(request.rawBody()).getBytes(StandardCharsets.UTF_8),
                    request.headers().getOrDefault("Wechatpay-Signature", "").getBytes(StandardCharsets.UTF_8))) {
                throw PaymentException.notificationInvalid();
            }
            String[] parts = request.rawBody().split("\\|", -1);
            if (parts.length != 5 || !starts.containsKey(parts[1])) { throw PaymentException.notificationInvalid(); }
            awaitRace();
            return new VerifiedPaymentNotification(channel(), parts[0], parts[1], parts[2], new BigDecimal(parts[3]), parts[4]);
        }
        String body(PaymentFixture fixture, String event, BigDecimal amount) {
            return event + "|" + fixture.merchantTradeNo() + "|controlled-provider-" + fixture.attemptId() + "|" + amount + "|HKD";
        }
        Map<String, String> headers(String body) {
            return Map.of("Wechatpay-Serial", "controlled-local-only", "Wechatpay-Nonce", "controlled-nonce",
                    "Wechatpay-Timestamp", Long.toString(Instant.now().getEpochSecond()), "Wechatpay-Signature", signature(body));
        }
        String signature(String body) {
            try {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(secret, "HmacSHA256"));
                return Base64.getEncoder().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
            } catch (Exception exception) { throw new IllegalStateException(exception); }
        }
        private void awaitRace() {
            CyclicBarrier current = barrier;
            if (current != null) {
                try { current.await(10, TimeUnit.SECONDS); }
                catch (Exception exception) { throw new IllegalStateException("controlled payment race barrier", exception); }
            }
        }
    }

    private enum ControlledLaunch implements PaymentChannelLaunch { INSTANCE }
}
