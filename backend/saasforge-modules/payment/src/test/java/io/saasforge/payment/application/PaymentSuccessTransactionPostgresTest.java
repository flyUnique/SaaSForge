package io.saasforge.payment.application;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.payment.adapter.persistence.mybatis.MybatisPlusPaymentAttemptRepository;
import io.saasforge.payment.adapter.persistence.mybatis.MybatisPlusPaymentCallbackRecordRepository;
import io.saasforge.payment.adapter.persistence.mybatis.MybatisPlusPaymentRepository;
import io.saasforge.payment.adapter.persistence.mybatis.PaymentAttemptMapper;
import io.saasforge.payment.adapter.persistence.mybatis.PaymentCallbackRecordMapper;
import io.saasforge.payment.adapter.persistence.mybatis.PaymentMapper;
import io.saasforge.payment.domain.Payment;
import io.saasforge.payment.domain.PaymentAttempt;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.domain.PaymentStatus;
import io.saasforge.payment.domain.PaymentSucceeded;
import io.saasforge.payment.port.PaymentChannelCloseRequest;
import io.saasforge.payment.port.PaymentChannelPort;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.payment.port.PaymentChannelStartRequest;
import io.saasforge.payment.port.PaymentChannelStartResult;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.PaymentTransactionSnapshot;
import io.saasforge.payment.port.VerifiedPaymentNotification;
import io.saasforge.security.AppContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

@Testcontainers
class PaymentSuccessTransactionPostgresTest {

    private static final Instant NOW = Instant.parse("2026-10-17T08:00:00Z");
    private static final BigDecimal AMOUNT = new BigDecimal("128.00");
    private static final PaymentNotificationRequest NOTIFICATION = new PaymentNotificationRequest(Map.of(), "verified-body");
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static JdbcTemplate jdbc;
    private static DataSourceTransactionManager transactionManager;
    private static MybatisPlusPaymentRepository payments;
    private static MybatisPlusPaymentAttemptRepository attempts;
    private static MybatisPlusPaymentCallbackRecordRepository callbacks;

    private final List<EventContext> publishedContexts = new CopyOnWriteArrayList<>();
    private final List<PaymentSucceeded> publishedEvents = new CopyOnWriteArrayList<>();
    private final AtomicInteger publicationAttempts = new AtomicInteger();
    private final TestChannel channel = new TestChannel();
    private MybatisPlusPaymentAttemptRepository observedAttempts;
    private PaymentApplicationService service;
    private RuntimeException publicationFailure;

    @BeforeAll
    static void database() throws Exception {
        var dataSource = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);
        PlatformSchemaFixture.initialize(dataSource);
        PlatformSchemaFixture.seedScope(dataSource, 2L, 1L);
        PlatformSchemaFixture.seedScope(dataSource, 3L, 1L);
        PlatformSchemaFixture.seedScope(dataSource, 2L, 2L);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("payment-test", new SpringManagedTransactionFactory(), dataSource));
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        configuration.addInterceptor(interceptor);
        configuration.addMapper(PaymentMapper.class);
        configuration.addMapper(PaymentAttemptMapper.class);
        configuration.addMapper(PaymentCallbackRecordMapper.class);
        var sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        payments = new MybatisPlusPaymentRepository(sql.getMapper(PaymentMapper.class));
        attempts = new MybatisPlusPaymentAttemptRepository(sql.getMapper(PaymentAttemptMapper.class));
        callbacks = new MybatisPlusPaymentCallbackRecordRepository(sql.getMapper(PaymentCallbackRecordMapper.class));
        jdbc.execute("create table payment_test_failure (table_name text primary key)");
        jdbc.execute("""
                create function payment_test_reject_success() returns trigger language plpgsql as $$
                begin
                    if new.status = 'SUCCEEDED' and exists (
                        select 1 from payment_test_failure where table_name = TG_TABLE_NAME
                    ) then
                        raise exception 'injected payment persistence failure';
                    end if;
                    return new;
                end $$
                """);
        for (String table : List.of("payment", "payment_attempt")) {
            jdbc.execute("create trigger payment_test_failure before update on " + table
                    + " for each row execute function payment_test_reject_success()");
        }
    }

    @BeforeEach
    void reset() {
        jdbc.execute("truncate payment_callback_record, payment_attempt, payment, payment_test_failure cascade");
        payments.save(payment(1001L, 1L, 2L));
        attempts.save(attempt(2001L, 1L, 1001L));
        observedAttempts = spy(attempts);
        var publisher = new EventPublisher() {
            @Override
            public EventEnvelope publish(DomainEvent event, EventContext context) {
                // A separate connection must already see the whole committed aggregate.
                assertCommittedSuccess();
                publicationAttempts.incrementAndGet();
                if (publicationFailure != null) {
                    throw publicationFailure;
                }
                publishedEvents.add((PaymentSucceeded) event);
                publishedContexts.add(context);
                return null;
            }
        };
        var verification = new TransactionTemplate(transactionManager);
        verification.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        var target = new PaymentApplicationService(payments, observedAttempts, callbacks,
                new PaymentChannelRegistry(List.of(channel)), publisher,
                id -> new AppContext(id, "app-" + id, "App " + id, 0L),
                verification, new TransactionTemplate(transactionManager),
                new AtomicLong(5000L)::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC));
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        service = (PaymentApplicationService) proxy.getProxy();
    }

    @ParameterizedTest
    @ValueSource(strings = {"payment", "payment_attempt"})
    void reconcileRollsBackEveryWriteAndReplaysTheSameProviderEvent(String failingTable) {
        assertRollbackAndReplay(failingTable, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"payment", "payment_attempt"})
    void closeRaceRollsBackEveryWriteAndReplaysTheSameProviderEvent(String failingTable) {
        assertRollbackAndReplay(failingTable, true);
    }

    private void assertRollbackAndReplay(String failingTable, boolean close) {
        jdbc.update("insert into payment_test_failure values (?)", failingTable);

        assertThatThrownBy(() -> complete(close)).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("injected payment persistence failure");

        assertThat(callbackCount()).isZero();
        assertThat(status("payment", 1001L)).isEqualTo("PENDING");
        assertThat(status("payment_attempt", 2001L)).isEqualTo("AWAITING_PAYMENT");
        assertThat(publishedEvents).isEmpty();
        jdbc.update("delete from payment_test_failure");

        assertThat(complete(close).status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(service.reconcile(command()).status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(callbackCount()).isOne();
        assertThat(status("payment_attempt", 2001L)).isEqualTo("SUCCEEDED");
        assertThat(publishedEvents).hasSize(1);
        assertThat(publishedContexts.getFirst().values()).containsEntry("tenantId", "1")
                .containsEntry("sourceAppId", "2").containsEntry("sourceAppCode", "app-2");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void concurrentCallbackAndReconcileCommitOnceAndBothReturnSuccess(boolean sameProviderEvent) throws Exception {
        channel.barrier = new CyclicBarrier(2);
        channel.callbackEvent = sameProviderEvent ? queryEvent() : "CALLBACK:2001";
        var bothReadAttempt = new CyclicBarrier(2);
        var readers = ConcurrentHashMap.<Long>newKeySet();
        doAnswer(invocation -> {
            Object current = invocation.callRealMethod();
            if (readers.add(Thread.currentThread().threadId())) {
                bothReadAttempt.await(10, TimeUnit.SECONDS);
            }
            return current;
        }).when(observedAttempts).findByMerchantTradeNo(PaymentChannel.WECHAT_JSAPI, "WP2001");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var callback = executor.submit(() -> service.handleNotification(PaymentChannel.WECHAT_JSAPI, NOTIFICATION));
            var query = executor.submit(() -> service.reconcile(command()));

            assertThat(callback.get(20, TimeUnit.SECONDS).status()).isEqualTo(PaymentStatus.SUCCEEDED);
            assertThat(query.get(20, TimeUnit.SECONDS).status()).isEqualTo(PaymentStatus.SUCCEEDED);
        }
        channel.barrier = null;
        assertThat(callbackCount()).isEqualTo(sameProviderEvent ? 1L : 2L);
        assertThat(jdbc.queryForObject("select version_no from payment where id=1001", Long.class)).isOne();
        assertThat(jdbc.queryForObject("select version_no from payment_attempt where id=2001", Long.class)).isOne();
        assertThat(publishedEvents).hasSize(1);
    }

    @Test
    void reconciliationRejectsWrongAppOrTenantAndPreservesOtherPayments() {
        payments.save(payment(1002L, 1L, 3L));
        attempts.save(attempt(2002L, 1L, 1002L));
        payments.save(payment(1003L, 2L, 2L));
        attempts.save(attempt(2003L, 2L, 1003L));
        assertThatThrownBy(() -> service.reconcile(new ReconcilePaymentCommand(1L, 3L, 1001L, 2001L)))
                .isInstanceOf(PaymentException.class);
        assertThatThrownBy(() -> service.reconcile(new ReconcilePaymentCommand(2L, 2L, 1001L, 2001L)))
                .isInstanceOf(PaymentException.class);

        assertThat(service.reconcile(command()).status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(payments.findById(1L, 1002L).orElseThrow().status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(payments.findById(2L, 1003L).orElseThrow().status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(callbackCount()).isOne();
        assertThat(publishedContexts.getFirst().values()).containsEntry("sourceAppId", "2");
    }

    @Test
    void joinedTransactionRollbackPublishesNothingAndDoesNotConsumeTheEvent() {
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            service.handleNotification(PaymentChannel.WECHAT_JSAPI, NOTIFICATION);
            assertThat(publishedEvents).isEmpty();
            transaction.setRollbackOnly();
        });
        assertThat(callbackCount()).isZero();
        assertThat(status("payment", 1001L)).isEqualTo("PENDING");
        assertThat(publishedEvents).isEmpty();

        assertThat(service.handleNotification(PaymentChannel.WECHAT_JSAPI, NOTIFICATION).status())
                .isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(publishedEvents).hasSize(1);
    }

    @Test
    void publicationFailureLeavesCommittedSuccessAndDuplicateReplayDoesNotRepublish() {
        publicationFailure = new IllegalStateException("event publisher unavailable");

        assertThatThrownBy(() -> service.reconcile(command()))
                .isInstanceOf(IllegalStateException.class).hasMessage("event publisher unavailable");

        assertThat(status("payment", 1001L)).isEqualTo("SUCCEEDED");
        assertThat(status("payment_attempt", 2001L)).isEqualTo("SUCCEEDED");
        assertThat(callbackCount()).isOne();
        publicationFailure = null;
        assertThat(service.reconcile(command()).status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(publicationAttempts).hasValue(1);
        assertThat(publishedEvents).isEmpty();
    }

    private PaymentView complete(boolean close) {
        return close ? service.close(new ClosePaymentCommand(2L, 1L, 1001L)) : service.reconcile(command());
    }

    private static ReconcilePaymentCommand command() {
        return new ReconcilePaymentCommand(1L, 2L, 1001L, 2001L);
    }

    private static String status(String table, long id) {
        return jdbc.queryForObject("select status from " + table + " where id = ?", String.class, id);
    }

    private static long callbackCount() {
        return jdbc.queryForObject("select count(*) from payment_callback_record", Long.class);
    }

    private static void assertCommittedSuccess() {
        try (var connection = jdbc.getDataSource().getConnection();
             var statement = connection.createStatement();
             var result = statement.executeQuery("""
                     select p.status, a.status, (select count(*) from payment_callback_record)
                     from payment p join payment_attempt a on a.payment_id = p.id where p.id = 1001
                     """)) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString(1)).isEqualTo("SUCCEEDED");
            assertThat(result.getString(2)).isEqualTo("SUCCEEDED");
            assertThat(result.getLong(3)).isPositive();
        } catch (java.sql.SQLException exception) {
            throw new IllegalStateException("cannot verify committed payment", exception);
        }
    }

    private static Payment payment(long id, long tenantId, long appId) {
        return new Payment(id, "P" + id, tenantId, appId, "TEST", "reference", AMOUNT, "HKD",
                PaymentStatus.PENDING, NOW.plusSeconds(900), "payment:" + id, null, 0L, NOW, NOW);
    }

    private static PaymentAttempt attempt(long id, long tenantId, long paymentId) {
        return new PaymentAttempt(id, tenantId, paymentId, PaymentChannel.WECHAT_JSAPI, "merchant",
                "WP" + id, null, PaymentAttemptStatus.AWAITING_PAYMENT, null, null, null, 0L, NOW, NOW);
    }

    private static String queryEvent() {
        return "QUERY:WECHAT_JSAPI:WP2001:provider-2001";
    }

    private static final class TestChannel implements PaymentChannelPort {
        private volatile CyclicBarrier barrier;
        private String callbackEvent = "CALLBACK:2001";

        @Override
        public PaymentChannel channel() {
            return PaymentChannel.WECHAT_JSAPI;
        }

        @Override
        public PaymentChannelStartResult start(PaymentChannelStartRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PaymentTransactionSnapshot query(PaymentChannelQuery request) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            awaitOtherCompletion();
            return new PaymentTransactionSnapshot(channel(), request.merchantTradeNo(), "provider-2001", AMOUNT, "HKD", true);
        }

        @Override
        public void close(PaymentChannelCloseRequest request) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            throw PaymentException.channelUnavailable();
        }

        @Override
        public VerifiedPaymentNotification verifyAndParse(PaymentNotificationRequest request) {
            awaitOtherCompletion();
            return new VerifiedPaymentNotification(channel(), callbackEvent, "WP2001", "provider-2001", AMOUNT, "HKD");
        }

        private void awaitOtherCompletion() {
            if (barrier != null) {
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                } catch (Exception exception) {
                    throw new IllegalStateException("payment test barrier failed", exception);
                }
            }
        }
    }
}
