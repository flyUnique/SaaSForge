package io.saasforge.app.db;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.payment.adapter.persistence.mybatis.MybatisPlusPaymentAttemptRepository;
import io.saasforge.payment.adapter.persistence.mybatis.MybatisPlusPaymentCallbackRecordRepository;
import io.saasforge.payment.adapter.persistence.mybatis.MybatisPlusPaymentRepository;
import io.saasforge.payment.adapter.persistence.mybatis.PaymentAttemptMapper;
import io.saasforge.payment.adapter.persistence.mybatis.PaymentCallbackRecordMapper;
import io.saasforge.payment.adapter.persistence.mybatis.PaymentMapper;
import io.saasforge.payment.application.CreatePaymentCommand;
import io.saasforge.payment.application.PaymentApplicationService;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.application.PaymentView;
import io.saasforge.payment.application.StartPaymentAttemptCommand;
import io.saasforge.payment.domain.Payment;
import io.saasforge.payment.domain.PaymentAttempt;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentCallbackRecord;
import io.saasforge.payment.domain.PaymentCallbackRecordResult;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(PaymentOptimisticLockIntegrationTest.PaymentMapperConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class PaymentOptimisticLockIntegrationTest {

    private static final Long TENANT_ID = 1L;
    private static final Long TENANT_TWO_ID = 2L;
    private static final Long PAYMENT_ID = 990001L;
    private static final Long ATTEMPT_ID = 990002L;
    private static final Long TENANT_TWO_PAYMENT_ID = 990003L;
    private static final Long TENANT_TWO_ATTEMPT_ID = 990004L;
    private static final Long CALLBACK_ID = 990005L;
    private static final Long DUPLICATE_CALLBACK_ID = 990006L;
    private static final Instant CREATED_AT = Instant.parse("2026-07-13T10:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PaymentMapper paymentMapper;

    @Autowired
    private PaymentAttemptMapper paymentAttemptMapper;

    @Autowired
    private PaymentCallbackRecordMapper paymentCallbackRecordMapper;

    @Autowired
    private PaymentApplicationService paymentApplicationService;

    @Autowired
    private ConcurrentCallbackTestChannel paymentTestChannel;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private MybatisPlusPaymentRepository paymentRepository;
    private MybatisPlusPaymentAttemptRepository paymentAttemptRepository;
    private MybatisPlusPaymentCallbackRecordRepository paymentCallbackRecordRepository;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUpRepositories() {
        jdbcTemplate.update("delete from payment_callback_record");
        jdbcTemplate.update("delete from payment_attempt");
        jdbcTemplate.update("delete from payment");
        jdbcTemplate.update("""
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode, created_at, updated_at
                ) values (?, 'payment-test-tenant-two', 'Payment Test Tenant Two', 'PLATFORM', 'ACTIVE', 'SHARED_SCHEMA', now(), now())
                on conflict (id) do nothing
                """, TENANT_TWO_ID);
        paymentRepository = new MybatisPlusPaymentRepository(paymentMapper);
        paymentAttemptRepository = new MybatisPlusPaymentAttemptRepository(paymentAttemptMapper);
        paymentCallbackRecordRepository = new MybatisPlusPaymentCallbackRecordRepository(paymentCallbackRecordMapper);
        paymentTestChannel.failNextStartCalls(0);
    }

    @Test
    void paymentRepositorySavesDomainTransitionAndRejectsAStaleSave() {
        Payment original = pendingPayment();
        paymentRepository.save(original);
        Payment current = paymentRepository.findById(TENANT_ID, PAYMENT_ID).orElseThrow();

        assertThat(current.versionNo()).isZero();
        paymentRepository.save(current.markSucceeded(CREATED_AT.plusSeconds(60)));

        assertOptimisticConflict(() -> paymentRepository.save(current.close(CREATED_AT.plusSeconds(61))));
        Payment persisted = paymentRepository.findById(TENANT_ID, PAYMENT_ID).orElseThrow();
        assertThat(persisted.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(persisted.versionNo()).isOne();
    }

    @Test
    void paymentAttemptRepositorySavesDomainTransitionAndRejectsAStaleSave() {
        paymentRepository.save(pendingPayment());
        PaymentAttempt original = initiatingAttempt();
        paymentAttemptRepository.save(original);
        PaymentAttempt current = paymentAttemptRepository.findById(TENANT_ID, ATTEMPT_ID).orElseThrow();

        assertThat(current.versionNo()).isZero();
        paymentAttemptRepository.save(current.awaitingPayment(CREATED_AT.plusSeconds(60)));

        assertOptimisticConflict(() -> paymentAttemptRepository.save(
                current.waitingManualConfirmation(CREATED_AT.plusSeconds(61))
        ));
        PaymentAttempt persisted = paymentAttemptRepository.findById(TENANT_ID, ATTEMPT_ID).orElseThrow();
        assertThat(persisted.status()).isEqualTo(PaymentAttemptStatus.AWAITING_PAYMENT);
        assertThat(persisted.versionNo()).isOne();
    }

    @Test
    void paymentRepositoriesRejectCrossTenantIdsWithoutMutatingStoredRecords() {
        Payment tenantOnePayment = pendingPayment();
        paymentRepository.save(tenantOnePayment);

        assertThatThrownBy(() -> paymentRepository.save(pendingPayment(TENANT_TWO_ID, PAYMENT_ID, "TWO-CROSS")))
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(paymentRepository.findById(TENANT_ID, PAYMENT_ID)).contains(tenantOnePayment);
        assertThat(paymentRepository.findById(TENANT_TWO_ID, PAYMENT_ID)).isEmpty();

        Payment tenantTwoPayment = pendingPayment(TENANT_TWO_ID, TENANT_TWO_PAYMENT_ID, "TWO");
        paymentRepository.save(tenantTwoPayment);
        PaymentAttempt tenantOneAttempt = initiatingAttempt();
        PaymentAttempt tenantTwoAttempt = initiatingAttempt(
                TENANT_TWO_ID, TENANT_TWO_PAYMENT_ID, TENANT_TWO_ATTEMPT_ID, "TWO"
        );
        paymentAttemptRepository.save(tenantOneAttempt);
        paymentAttemptRepository.save(tenantTwoAttempt);

        assertThatThrownBy(() -> paymentAttemptRepository.save(
                initiatingAttempt(TENANT_TWO_ID, TENANT_TWO_PAYMENT_ID, ATTEMPT_ID, "TWO-CROSS")
        )).isInstanceOf(DuplicateKeyException.class);
        assertThat(paymentAttemptRepository.findById(TENANT_ID, ATTEMPT_ID)).contains(tenantOneAttempt);
        assertThat(paymentAttemptRepository.findById(TENANT_TWO_ID, ATTEMPT_ID)).isEmpty();

        PaymentCallbackRecord tenantOneCallback = callbackRecord(TENANT_ID, PAYMENT_ID, ATTEMPT_ID, CALLBACK_ID, "ONE");
        paymentCallbackRecordRepository.save(tenantOneCallback);

        assertOptimisticConflict(() -> paymentCallbackRecordRepository.save(
                callbackRecord(TENANT_TWO_ID, TENANT_TWO_PAYMENT_ID, TENANT_TWO_ATTEMPT_ID, CALLBACK_ID, "TWO-CROSS")
        ));
        assertThat(callbackCount(TENANT_ID, CALLBACK_ID)).isOne();
        assertThat(callbackCount(TENANT_TWO_ID, CALLBACK_ID)).isZero();
        assertThat(callbackProviderEventId(CALLBACK_ID)).isEqualTo(tenantOneCallback.providerEventId());
    }

    @Test
    void callbackRepositoryKeepsRecordsAppendOnlyAndReturnsAPaymentConflictForAnExistingTenantRecord() {
        paymentRepository.save(pendingPayment());
        paymentAttemptRepository.save(initiatingAttempt());
        PaymentCallbackRecord callbackRecord = callbackRecord(TENANT_ID, PAYMENT_ID, ATTEMPT_ID, CALLBACK_ID, "ONE");
        paymentCallbackRecordRepository.save(callbackRecord);

        assertOptimisticConflict(() -> paymentCallbackRecordRepository.save(callbackRecord));

        assertThat(callbackCount(TENANT_ID, CALLBACK_ID)).isOne();
        assertThat(callbackVersion(CALLBACK_ID)).isZero();
    }

    @Test
    void callbackRepositoryTranslatesProviderEventIdDuplicateIntoAPaymentConflict() {
        paymentRepository.save(pendingPayment());
        paymentAttemptRepository.save(initiatingAttempt());
        PaymentCallbackRecord firstCallback = callbackRecord(TENANT_ID, PAYMENT_ID, ATTEMPT_ID, CALLBACK_ID, "ONE");
        PaymentCallbackRecord duplicateCallback = callbackRecord(
                TENANT_ID,
                PAYMENT_ID,
                ATTEMPT_ID,
                DUPLICATE_CALLBACK_ID,
                "TWO",
                firstCallback.providerEventId()
        );
        paymentCallbackRecordRepository.save(firstCallback);

        assertOptimisticConflict(() -> paymentCallbackRecordRepository.save(duplicateCallback));

        assertThat(callbackCount(TENANT_ID, CALLBACK_ID)).isOne();
        assertThat(callbackCount(TENANT_ID, DUPLICATE_CALLBACK_ID)).isZero();
        assertThat(callbackCountByProviderEventId(firstCallback.providerEventId())).isOne();
    }

    @Test
    void paymentInsertIfAbsentKeepsThePostgresTransactionUsableAfterAnIdempotencyConflict() {
        Payment original = pendingPayment();
        Payment duplicate = duplicatePaymentWithSameIdempotencyKey();
        assertThat(paymentRepository.insertIfAbsent(original)).isTrue();

        Boolean existingRecordCanBeRead = new TransactionTemplate(transactionManager).execute(status -> {
            assertThat(paymentRepository.insertIfAbsent(duplicate)).isFalse();
            return paymentRepository.findByIdempotencyKey(
                    TENANT_ID,
                    original.sourceAppId(),
                    original.idempotencyKey()
            ).isPresent();
        });

        assertThat(existingRecordCanBeRead).isTrue();
        assertThat(paymentCountByIdempotencyKey(original.idempotencyKey())).isOne();
    }

    @Test
    void callbackInsertIfAbsentKeepsThePostgresTransactionUsableAfterAnEventConflict() {
        paymentRepository.save(pendingPayment());
        paymentAttemptRepository.save(initiatingAttempt());
        PaymentCallbackRecord original = callbackRecord(TENANT_ID, PAYMENT_ID, ATTEMPT_ID, CALLBACK_ID, "ONE");
        PaymentCallbackRecord duplicate = callbackRecord(
                TENANT_ID,
                PAYMENT_ID,
                ATTEMPT_ID,
                DUPLICATE_CALLBACK_ID,
                "TWO",
                original.providerEventId()
        );
        assertThat(paymentCallbackRecordRepository.insertIfAbsent(original)).isTrue();

        Boolean eventCanBeRead = new TransactionTemplate(transactionManager).execute(status -> {
            assertThat(paymentCallbackRecordRepository.insertIfAbsent(duplicate)).isFalse();
            return paymentCallbackRecordRepository.existsByProviderEventId(
                    TENANT_ID,
                    PaymentChannel.WECHAT_JSAPI,
                    original.providerEventId()
            );
        });

        assertThat(eventCanBeRead).isTrue();
        assertThat(callbackCountByProviderEventId(original.providerEventId())).isOne();
    }

    @Test
    void retryAfterChannelStartFailureRefreshesTheAttemptVersionBeforeWaitingStateWriteback() {
        paymentRepository.save(pendingPayment());
        paymentTestChannel.failNextStartCalls(1);
        StartPaymentAttemptCommand command = new StartPaymentAttemptCommand(
                1L,
                TENANT_ID,
                PAYMENT_ID,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-main",
                "retry version refresh test",
                null
        );

        assertThatThrownBy(() -> paymentApplicationService.start(command))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_CHANNEL_UNAVAILABLE");
        List<PaymentAttempt> failedAttempts = paymentAttemptRepository.findByPaymentId(TENANT_ID, PAYMENT_ID);
        assertThat(failedAttempts).hasSize(1);
        PaymentAttempt failedAttempt = failedAttempts.getFirst();
        assertThat(failedAttempt.status()).isEqualTo(PaymentAttemptStatus.FAILED);

        assertThatCode(() -> paymentApplicationService.start(command)).doesNotThrowAnyException();

        List<PaymentAttempt> retriedAttempts = paymentAttemptRepository.findByPaymentId(TENANT_ID, PAYMENT_ID);
        assertThat(retriedAttempts).hasSize(1);
        PaymentAttempt retriedAttempt = retriedAttempts.getFirst();
        assertThat(retriedAttempt.id()).isEqualTo(failedAttempt.id());
        assertThat(retriedAttempt.merchantTradeNo()).isEqualTo(failedAttempt.merchantTradeNo());
        assertThat(retriedAttempt.status()).isEqualTo(PaymentAttemptStatus.AWAITING_PAYMENT);
        assertThat(retriedAttempt.versionNo()).isEqualTo(3L);
    }

    @Test
    void retryAfterChannelStartFailureRefreshesTheAttemptVersionBeforeFailureWriteback() {
        paymentRepository.save(pendingPayment());
        paymentTestChannel.failNextStartCalls(2);
        StartPaymentAttemptCommand command = new StartPaymentAttemptCommand(
                1L,
                TENANT_ID,
                PAYMENT_ID,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-main",
                "retry failure version refresh test",
                null
        );

        assertThatThrownBy(() -> paymentApplicationService.start(command))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_CHANNEL_UNAVAILABLE");
        PaymentAttempt firstFailure = paymentAttemptRepository.findByPaymentId(TENANT_ID, PAYMENT_ID).getFirst();

        assertThatThrownBy(() -> paymentApplicationService.start(command))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_CHANNEL_UNAVAILABLE");

        List<PaymentAttempt> retriedAttempts = paymentAttemptRepository.findByPaymentId(TENANT_ID, PAYMENT_ID);
        assertThat(retriedAttempts).hasSize(1);
        PaymentAttempt secondFailure = retriedAttempts.getFirst();
        assertThat(secondFailure.id()).isEqualTo(firstFailure.id());
        assertThat(secondFailure.merchantTradeNo()).isEqualTo(firstFailure.merchantTradeNo());
        assertThat(secondFailure.status()).isEqualTo(PaymentAttemptStatus.FAILED);
        assertThat(secondFailure.failureCode()).isEqualTo("PAYMENT_CHANNEL_START_FAILED");
        assertThat(secondFailure.versionNo()).isEqualTo(3L);
    }

    @Test
    void concurrentCreateUsesPostgresConflictPathWithoutAbortingTheTransaction() throws Exception {
        List<PaymentView> results = invokeConcurrently(() -> paymentApplicationService.create(new CreatePaymentCommand(
                1L,
                TENANT_ID,
                "ORDER",
                "ORDER-CONCURRENT-CREATE",
                new BigDecimal("128.00"),
                "HKD",
                CREATED_AT.plusSeconds(3_600),
                "payment-concurrent-create"
        )));

        assertThat(results)
                .extracting(PaymentView::paymentId)
                .doesNotContainNull()
                .hasSize(2)
                .containsOnly(results.getFirst().paymentId());
        assertThat(results).extracting(PaymentView::idempotent).containsExactlyInAnyOrder(false, true);
        assertThat(paymentCountByIdempotencyKey("payment-concurrent-create")).isOne();
    }

    @Test
    void concurrentCallbackUsesPostgresConflictPathWithoutDoubleSuccess() throws Exception {
        paymentRepository.save(pendingPayment());
        paymentAttemptRepository.save(initiatingAttempt().awaitingPayment(CREATED_AT.plusSeconds(1)));

        List<PaymentView> results = invokeConcurrently(() -> paymentApplicationService.handleNotification(
                PaymentChannel.WECHAT_JSAPI,
                new PaymentNotificationRequest(Map.of("Wechatpay-Signature", "test-signature"), "{\"id\":\"event\"}")
        ));

        assertThat(results).extracting(PaymentView::status).containsOnly(PaymentStatus.SUCCEEDED);
        assertThat(paymentRepository.findById(TENANT_ID, PAYMENT_ID)).get()
                .extracting(Payment::status)
                .isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(callbackCountByProviderEventId("EVENT-CONCURRENT-CALLBACK")).isOne();
    }

    private static void assertOptimisticConflict(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(ApplicationException.class)
                .satisfies(exception -> {
                    ApplicationException applicationException = (ApplicationException) exception;
                    assertThat(applicationException.errorType()).isEqualTo(ErrorType.CONFLICT);
                    assertThat(applicationException.errorCode()).isEqualTo("PAYMENT_OPTIMISTIC_LOCK_CONFLICT");
                });
    }

    private static Payment pendingPayment() {
        return pendingPayment(TENANT_ID, PAYMENT_ID, "ONE");
    }

    private static Payment pendingPayment(Long tenantId, Long paymentId, String suffix) {
        return new Payment(
                paymentId,
                "PAY-OPTIMISTIC-LOCK-" + suffix,
                tenantId,
                1L,
                "ORDER",
                "ORDER-OPTIMISTIC-" + suffix,
                new BigDecimal("128.00"),
                "HKD",
                PaymentStatus.PENDING,
                CREATED_AT.plusSeconds(3_600),
                "idempotency-optimistic-lock-" + suffix,
                null,
                0L,
                CREATED_AT,
                CREATED_AT
        );
    }

    private static Payment duplicatePaymentWithSameIdempotencyKey() {
        Payment original = pendingPayment();
        return new Payment(
                990007L,
                "PAY-OPTIMISTIC-LOCK-DUPLICATE",
                original.tenantId(),
                original.sourceAppId(),
                original.bizType(),
                original.bizId(),
                original.amount(),
                original.currency(),
                original.status(),
                original.expiresAt(),
                original.idempotencyKey(),
                original.succeededAt(),
                original.versionNo(),
                original.createdAt(),
                original.updatedAt()
        );
    }

    private static PaymentAttempt initiatingAttempt() {
        return initiatingAttempt(TENANT_ID, PAYMENT_ID, ATTEMPT_ID, "ONE");
    }

    private static PaymentAttempt initiatingAttempt(Long tenantId, Long paymentId, Long attemptId, String suffix) {
        return new PaymentAttempt(
                attemptId,
                tenantId,
                paymentId,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-main",
                "TRADE-OPTIMISTIC-LOCK-" + suffix,
                null,
                PaymentAttemptStatus.INITIATING,
                null,
                null,
                null,
                0L,
                CREATED_AT,
                CREATED_AT
        );
    }

    private static PaymentCallbackRecord callbackRecord(
            Long tenantId,
            Long paymentId,
            Long attemptId,
            Long callbackId,
            String suffix
    ) {
        return callbackRecord(
                tenantId,
                paymentId,
                attemptId,
                callbackId,
                suffix,
                "EVENT-OPTIMISTIC-LOCK-" + suffix
        );
    }

    private static PaymentCallbackRecord callbackRecord(
            Long tenantId,
            Long paymentId,
            Long attemptId,
            Long callbackId,
            String suffix,
            String providerEventId
    ) {
        return new PaymentCallbackRecord(
                callbackId,
                tenantId,
                paymentId,
                attemptId,
                PaymentChannel.WECHAT_JSAPI,
                providerEventId,
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                PaymentCallbackRecordResult.ACCEPTED,
                0L,
                CREATED_AT,
                CREATED_AT
        );
    }

    private long callbackCount(Long tenantId, Long callbackId) {
        return jdbcTemplate.queryForObject(
                "select count(*) from payment_callback_record where tenant_id = ? and id = ?",
                Long.class,
                tenantId,
                callbackId
        );
    }

    private String callbackProviderEventId(Long callbackId) {
        return jdbcTemplate.queryForObject(
                "select provider_event_id from payment_callback_record where id = ?",
                String.class,
                callbackId
        );
    }

    private long callbackCountByProviderEventId(String providerEventId) {
        return jdbcTemplate.queryForObject(
                "select count(*) from payment_callback_record where channel = ? and provider_event_id = ?",
                Long.class,
                PaymentChannel.WECHAT_JSAPI.name(),
                providerEventId
        );
    }

    private long callbackVersion(Long callbackId) {
        return jdbcTemplate.queryForObject(
                "select version_no from payment_callback_record where id = ?",
                Long.class,
                callbackId
        );
    }

    private long paymentCountByIdempotencyKey(String idempotencyKey) {
        return jdbcTemplate.queryForObject(
                "select count(*) from payment where tenant_id = ? and idempotency_key = ?",
                Long.class,
                TENANT_ID,
                idempotencyKey
        );
    }

    private static <T> List<T> invokeConcurrently(Callable<T> operation) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = List.of(
                    executor.submit(() -> invokeWhenStarted(operation, ready, start)),
                    executor.submit(() -> invokeWhenStarted(operation, ready, start))
            );
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(futures.get(0).get(20, TimeUnit.SECONDS), futures.get(1).get(20, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    private static <T> T invokeWhenStarted(Callable<T> operation, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("concurrent test did not start");
        }
        return operation.call();
    }

    @TestConfiguration
    static class PaymentMapperConfiguration {

        @Bean
        ConcurrentCallbackTestChannel paymentTestChannel() {
            return new ConcurrentCallbackTestChannel();
        }
    }

    private static final class ConcurrentCallbackTestChannel implements PaymentChannelPort {
        private final CyclicBarrier callbackBarrier = new CyclicBarrier(2);
        private final AtomicInteger remainingStartFailures = new AtomicInteger();

        private void failNextStartCalls(int numberOfFailures) {
            remainingStartFailures.set(numberOfFailures);
        }

        @Override
        public PaymentChannel channel() {
            return PaymentChannel.WECHAT_JSAPI;
        }

        @Override
        public PaymentChannelStartResult start(PaymentChannelStartRequest request) {
            if (remainingStartFailures.getAndUpdate(remaining -> Math.max(0, remaining - 1)) > 0) {
                throw new IllegalStateException("transient payment channel failure");
            }
            return new PaymentChannelStartResult(PaymentAttemptStatus.AWAITING_PAYMENT, TestPaymentLaunch.INSTANCE);
        }

        @Override
        public PaymentTransactionSnapshot query(PaymentChannelQuery request) {
            throw new UnsupportedOperationException("not used by this test channel");
        }

        @Override
        public void close(PaymentChannelCloseRequest request) {
            throw new UnsupportedOperationException("not used by this test channel");
        }

        @Override
        public VerifiedPaymentNotification verifyAndParse(PaymentNotificationRequest request) {
            try {
                callbackBarrier.await(10, TimeUnit.SECONDS);
            } catch (Exception exception) {
                throw new IllegalStateException("callback test barrier failed", exception);
            }
            return new VerifiedPaymentNotification(
                    PaymentChannel.WECHAT_JSAPI,
                    "EVENT-CONCURRENT-CALLBACK",
                    "TRADE-OPTIMISTIC-LOCK-ONE",
                    "4200000001",
                    new BigDecimal("128.00"),
                    "HKD"
            );
        }
    }

    private enum TestPaymentLaunch implements PaymentChannelLaunch {
        INSTANCE
    }
}
