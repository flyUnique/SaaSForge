package io.saasforge.payment.application;

import io.saasforge.event.model.EventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.payment.domain.Payment;
import io.saasforge.payment.domain.PaymentAttempt;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.domain.PaymentStatus;
import io.saasforge.payment.domain.PaymentSucceeded;
import io.saasforge.payment.port.PaymentAttemptRepository;
import io.saasforge.payment.port.PaymentCallbackRecordRepository;
import io.saasforge.payment.port.PaymentChannelLaunch;
import io.saasforge.payment.port.PaymentChannelPort;
import io.saasforge.payment.port.PaymentChannelStartRequest;
import io.saasforge.payment.port.PaymentChannelStartResult;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.PaymentOptimisticLockException;
import io.saasforge.payment.port.PaymentRepository;
import io.saasforge.payment.port.PaymentTransactionSnapshot;
import io.saasforge.payment.port.VerifiedPaymentNotification;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class PaymentApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-13T00:00:00Z");

    @Mock
    private PaymentRepository payments;
    @Mock
    private PaymentAttemptRepository attempts;
    @Mock
    private PaymentCallbackRecordRepository callbackRecords;
    @Mock
    private PaymentChannelRegistry registry;
    @Mock
    private PaymentChannelPort wechatChannel;
    @Mock
    private EventPublisher events;
    @Mock
    private AppContextResolver appContextResolver;
    @Mock
    private PaymentChannelLaunch launch;
    @Captor
    private ArgumentCaptor<PaymentSucceeded> eventCaptor;
    @Captor
    private ArgumentCaptor<EventContext> eventContextCaptor;

    private final Map<Long, PaymentAttempt> savedAttempts = new HashMap<>();
    private PaymentApplicationService service;

    @BeforeEach
    void setUp() {
        savedAttempts.clear();
        service = new PaymentApplicationService(
                payments,
                attempts,
                callbackRecords,
                registry,
                events,
                appContextResolver,
                TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction(),
                new AtomicLong(5000L)::incrementAndGet,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        lenient().when(appContextResolver.requireAppContext(1L)).thenReturn(new AppContext(1L, "app-one", "App One", 0L));
        lenient().when(payments.findByIdForUpdate(any(), any())).thenAnswer(invocation ->
                payments.findById(invocation.getArgument(0), invocation.getArgument(1)));
        lenient().when(appContextResolver.requireAppContext(2L))
                .thenReturn(new AppContext(2L, "app-b", "Secondary App", 7L));
        lenient().when(attempts.findById(any(), any())).thenAnswer(invocation -> Optional.ofNullable(
                savedAttempts.get(invocation.getArgument(1))
        ));
        lenient().doAnswer(invocation -> {
            PaymentAttempt saved = invocation.getArgument(0);
            savedAttempts.put(saved.id(), saved);
            return null;
        }).when(attempts).save(any(PaymentAttempt.class));
    }

    @Test
    void externalPaymentChannelOperationsDoNotRunInsideDatabaseTransaction() throws Exception {
        assertTransactionSuspended(PaymentApplicationService.class.getMethod("start", StartPaymentAttemptCommand.class));
        assertTransactionSuspended(PaymentApplicationService.class.getMethod("reconcile", ReconcilePaymentCommand.class));
        assertTransactionSuspended(PaymentApplicationService.class.getMethod("close", ClosePaymentCommand.class));
    }

    @Test
    void sameTenantIdempotencyKeyReturnsExistingPaymentWithoutChangingAmount() {
        Payment existing = pendingPayment();
        when(payments.findByIdempotencyKey(1L, 1L, "bill:100:payment")).thenReturn(Optional.of(existing));

        PaymentView result = service.create(new CreatePaymentCommand(
                1L,
                1L,
                "BILL",
                "100",
                new BigDecimal("99.99"),
                "CNY",
                NOW.plusSeconds(900),
                "bill:100:payment"
        ));

        assertThat(result.idempotent()).isTrue();
        assertThat(result.amount()).isEqualByComparingTo("88.50");
        verify(payments, never()).save(any());
    }

    @Test
    void createReturnsExistingPaymentAfterAtomicIdempotencyInsertConflict() {
        Payment existing = pendingPayment();
        when(payments.findByIdempotencyKey(1L, 1L, "bill:100:payment"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existing));
        when(payments.insertIfAbsent(any(Payment.class))).thenReturn(false);

        PaymentView result = service.create(new CreatePaymentCommand(
                1L,
                1L,
                "BILL",
                "100",
                new BigDecimal("99.99"),
                "CNY",
                NOW.plusSeconds(900),
                "bill:100:payment"
        ));

        assertThat(result.idempotent()).isTrue();
        assertThat(result.paymentId()).isEqualTo(existing.id());
        verify(payments, never()).save(any());
    }

    @Test
    void createPaymentPersistsSourceAppId() {
        when(payments.findByIdempotencyKey(1L, 2L, "bill:100:app-b-payment"))
                .thenReturn(Optional.empty());
        when(payments.insertIfAbsent(any(Payment.class))).thenReturn(true);
        ArgumentCaptor<Payment> paymentCaptor = ArgumentCaptor.forClass(Payment.class);

        PaymentView result = service.create(new CreatePaymentCommand(
                2L,
                1L,
                "BILL",
                "100",
                new BigDecimal("88.50"),
                "CNY",
                NOW.plusSeconds(900),
                "bill:100:app-b-payment"
        ));

        assertThat(result.idempotent()).isFalse();
        verify(payments).insertIfAbsent(paymentCaptor.capture());
        assertThat(paymentCaptor.getValue().sourceAppId()).isEqualTo(2L);
    }

    @Test
    void sameTenantIdempotencyKeyIsScopedBySourceApp() {
        when(payments.findByIdempotencyKey(1L, 2L, "shared-payment-key"))
                .thenReturn(Optional.empty());
        when(payments.insertIfAbsent(any(Payment.class))).thenReturn(true);

        PaymentView result = service.create(new CreatePaymentCommand(
                2L,
                1L,
                "BILL",
                "100",
                new BigDecimal("88.50"),
                "CNY",
                NOW.plusSeconds(900),
                "shared-payment-key"
        ));

        assertThat(result.idempotent()).isFalse();
        verify(payments).findByIdempotencyKey(1L, 2L, "shared-payment-key");
    }

    @Test
    void matchingVerifiedCallbackSucceedsAndPublishesExactlyOnce() {
        PaymentAttempt attempt = awaitingWechatAttempt();
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.verifyAndParse(rawNotification())).thenReturn(verifiedNotification());
        when(attempts.findByMerchantTradeNo(PaymentChannel.WECHAT_JSAPI, "WP2001"))
                .thenReturn(Optional.of(attempt));
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment()));
        when(callbackRecords.existsByProviderEventId(1L, PaymentChannel.WECHAT_JSAPI, "WX-EVENT-2001"))
                .thenReturn(false, true);
        when(callbackRecords.insertIfAbsent(any())).thenReturn(true);

        service.handleNotification(PaymentChannel.WECHAT_JSAPI, rawNotification());
        service.handleNotification(PaymentChannel.WECHAT_JSAPI, rawNotification());

        verify(events, times(1)).publishAfterCommit(eventCaptor.capture(), eventContextCaptor.capture());
        assertThat(eventCaptor.getValue().paymentId()).isEqualTo(1001L);
        assertPaymentEventContext(eventContextCaptor.getValue());
    }

    @Test
    void callbackPublishesPaymentSucceededWithPersistedSourceApp() {
        PaymentAttempt attempt = awaitingWechatAttempt();
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.verifyAndParse(rawNotification())).thenReturn(verifiedNotification());
        when(attempts.findByMerchantTradeNo(PaymentChannel.WECHAT_JSAPI, "WP2001"))
                .thenReturn(Optional.of(attempt));
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment(2L)));
        when(callbackRecords.existsByProviderEventId(1L, PaymentChannel.WECHAT_JSAPI, "WX-EVENT-2001"))
                .thenReturn(false);
        when(callbackRecords.insertIfAbsent(any())).thenReturn(true);

        service.handleNotification(PaymentChannel.WECHAT_JSAPI, rawNotification());

        verify(events).publishAfterCommit(eventCaptor.capture(), eventContextCaptor.capture());
        assertThat(eventCaptor.getValue().paymentId()).isEqualTo(1001L);
        assertPaymentEventContext(eventContextCaptor.getValue(), new AppContext(2L, "app-b", "Secondary App", 7L));
    }

    @Test
    void mismatchedCallbackAmountCannotChangeStatus() {
        PaymentAttempt attempt = awaitingWechatAttempt();
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.verifyAndParse(rawNotification())).thenReturn(new VerifiedPaymentNotification(
                PaymentChannel.WECHAT_JSAPI,
                "WX-EVENT-2001",
                "WP2001",
                "4200000001",
                new BigDecimal("88.51"),
                "CNY"
        ));
        when(attempts.findByMerchantTradeNo(PaymentChannel.WECHAT_JSAPI, "WP2001"))
                .thenReturn(Optional.of(attempt));
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment()));

        assertThatThrownBy(() -> service.handleNotification(PaymentChannel.WECHAT_JSAPI, rawNotification()))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_NOTIFICATION_AMOUNT_MISMATCH");

        verify(payments, never()).save(any());
        verify(attempts, never()).save(any());
    }

    @Test
    void callbackAtomicConflictReturnsTheCommittedPaymentWithoutFurtherStateMutation() {
        Payment pending = pendingPayment();
        Payment succeeded = pending.markSucceeded(NOW);
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.verifyAndParse(rawNotification())).thenReturn(verifiedNotification());
        when(attempts.findByMerchantTradeNo(PaymentChannel.WECHAT_JSAPI, "WP2001"))
                .thenReturn(Optional.of(awaitingWechatAttempt()));
        when(payments.findById(1L, 1001L))
                .thenReturn(Optional.of(pending))
                .thenReturn(Optional.of(succeeded));
        when(callbackRecords.existsByProviderEventId(1L, PaymentChannel.WECHAT_JSAPI, "WX-EVENT-2001"))
                .thenReturn(false);
        when(callbackRecords.insertIfAbsent(any())).thenReturn(false);

        PaymentView duplicate = service.handleNotification(PaymentChannel.WECHAT_JSAPI, rawNotification());

        assertThat(duplicate.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        verify(attempts, never()).save(any());
        verify(payments, never()).save(any());
        verify(events, never()).publishAfterCommit(any(), any());
    }

    @Test
    void startPersistsInitiatingAttemptBeforeCallingChannel() {
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment()));
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.start(any())).thenReturn(new PaymentChannelStartResult(
                PaymentAttemptStatus.AWAITING_PAYMENT,
                launch
        ));

        PaymentChannelStartResult result = service.start(new StartPaymentAttemptCommand(
                1L,
                1L,
                1001L,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-direct",
                "Payment P1001",
                "transient-payer-reference"
        ));

        assertThat(result.launch()).isSameAs(launch);
        verify(attempts, times(2)).save(any(PaymentAttempt.class));
    }

    @Test
    void unknownProviderStartKeepsTheOriginalAttemptEligibleForReconciliation() {
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment(2L)));
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.start(any())).thenThrow(PaymentException.providerResultUnknown());

        assertThatThrownBy(() -> service.start(new StartPaymentAttemptCommand(
                2L, 1L, 1001L, PaymentChannel.WECHAT_JSAPI, "wechat-direct", "Payment P1001", "synthetic-payer"
        ))).isInstanceOfSatisfying(PaymentException.class,
                exception -> assertThat(exception.errorCode()).isEqualTo("PAYMENT_PROVIDER_RESULT_UNKNOWN"));

        assertThat(savedAttempts.values()).singleElement().satisfies(attempt -> {
            assertThat(attempt.status()).isEqualTo(PaymentAttemptStatus.INITIATING);
            assertThat(attempt.merchantTradeNo()).isEqualTo("WP5001");
        });
        verify(attempts, times(1)).save(any(PaymentAttempt.class));
        var request = ArgumentCaptor.forClass(PaymentChannelStartRequest.class);
        verify(wechatChannel).start(request.capture());
        assertThat(request.getValue().sourceAppId()).isEqualTo(2L);
        assertThat(request.getValue().tenantId()).isEqualTo(1L);
    }

    @Test
    void wechatStartWritesInfoLogWithoutPayerReference(CapturedOutput output) {
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment()));
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.start(any())).thenReturn(new PaymentChannelStartResult(
                PaymentAttemptStatus.AWAITING_PAYMENT,
                launch
        ));

        service.start(new StartPaymentAttemptCommand(
                1L,
                1L,
                1001L,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-direct",
                "Payment P1001",
                "transient-payer-reference"
        ));

        assertThat(output.getOut())
                .contains("paymentAttemptStartRequested")
                .contains("channel=WECHAT_JSAPI")
                .contains("merchantProfileCode=wechat-direct")
                .contains("wechat payment start requested")
                .contains("tenantId=1")
                .contains("paymentId=1001")
                .contains("attemptId=5001")
                .contains("merchantTradeNo=WP5001")
                .contains("amount=88.50")
                .contains("currency=CNY")
                .contains("paymentAttemptStartCompleted")
                .contains("wechat payment start accepted")
                .contains("attemptStatus=AWAITING_PAYMENT")
                .doesNotContain("transient-payer-reference");
    }

    @Test
    void startRejectsPaymentFromDifferentSourceApp() {
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment(2L)));

        assertThatThrownBy(() -> service.start(new StartPaymentAttemptCommand(
                1L,
                1L,
                1001L,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-direct",
                "Payment P1001",
                "transient-payer-reference"
        ))).isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_NOT_FOUND");

        verifyNoInteractions(registry, attempts, wechatChannel);
    }

    @Test
    void duplicateManualConfirmationReturnsExistingPaymentWithoutPublishingAgain() {
        PaymentAttempt waiting = waitingManualAttempt();
        PaymentAttempt succeeded = waiting.succeed("manual-reference", NOW);
        Payment succeededPayment = pendingPayment().markSucceeded(NOW);
        when(attempts.findById(1L, 2001L))
                .thenReturn(Optional.of(waiting))
                .thenReturn(Optional.of(succeeded));
        when(attempts.findByMerchantTradeNo(PaymentChannel.MANUAL_TRANSFER, "WP2001"))
                .thenReturn(Optional.of(waiting))
                .thenReturn(Optional.of(succeeded));
        when(payments.findById(1L, 1001L))
                .thenReturn(Optional.of(pendingPayment()))
                .thenReturn(Optional.of(pendingPayment()))
                .thenReturn(Optional.of(succeededPayment));
        when(callbackRecords.existsByProviderEventId(
                eq(1L), eq(PaymentChannel.MANUAL_TRANSFER), any(String.class)))
                .thenReturn(false, true);
        when(callbackRecords.insertIfAbsent(any())).thenReturn(true);

        service.confirmManual(new ConfirmManualPaymentCommand(1L, 1L, 1001L, 2001L, "manual-reference"));
        PaymentView duplicate = service.confirmManual(
                new ConfirmManualPaymentCommand(1L, 1L, 1001L, 2001L, "manual-reference")
        );

        assertThat(duplicate.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        verify(events, times(1)).publishAfterCommit(any(PaymentSucceeded.class), any());
    }

    @Test
    void confirmManualRejectsPaymentFromDifferentSourceApp() {
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment(2L)));

        assertThatThrownBy(() -> service.confirmManual(
                new ConfirmManualPaymentCommand(1L, 1L, 1001L, 2001L, "manual-reference")
        )).isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_NOT_FOUND");

        verifyNoInteractions(attempts, callbackRecords, events);
    }

    @Test
    void startDoesNotConvertPersistenceConflictIntoChannelFailure() {
        AtomicInteger saveCalls = new AtomicInteger();
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment()));
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.start(any())).thenReturn(new PaymentChannelStartResult(
                PaymentAttemptStatus.AWAITING_PAYMENT,
                launch
        ));
        doAnswer(invocation -> {
            PaymentAttempt saved = invocation.getArgument(0);
            savedAttempts.put(saved.id(), saved);
            if (saveCalls.incrementAndGet() == 2) {
                throw new PaymentOptimisticLockException("payment attempt", null);
            }
            return null;
        }).when(attempts).save(any(PaymentAttempt.class));

        assertThatThrownBy(() -> service.start(new StartPaymentAttemptCommand(
                1L,
                1L,
                1001L,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-direct",
                "Payment P1001",
                null
        ))).isInstanceOf(PaymentOptimisticLockException.class);

        assertThat(saveCalls).hasValue(2);
    }

    @Test
    void reconcileRejectsAResultWithTheWrongChannelBeforeMutatingPaymentState() {
        Payment target = pendingPayment();
        PaymentAttempt targetAttempt = awaitingWechatAttempt();
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(target));
        when(attempts.findById(1L, 2001L)).thenReturn(Optional.of(targetAttempt));
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.query(any())).thenReturn(new PaymentTransactionSnapshot(
                PaymentChannel.MANUAL_TRANSFER,
                "WP2001",
                "manual-transaction",
                new BigDecimal("88.50"),
                "CNY",
                true
        ));

        assertThatThrownBy(() -> service.reconcile(new ReconcilePaymentCommand(1L, 1L, 1001L, 2001L)))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_NOTIFICATION_INVALID");

        verify(attempts, never()).save(any());
        verify(attempts, never()).findByMerchantTradeNo(any(), any());
        verify(payments, never()).save(any());
        verify(events, never()).publishAfterCommit(any(), any());
    }

    @Test
    void reconcileRejectsAResultForAnotherTenantPaymentBeforeSharedSuccessHandling() {
        Payment target = pendingPayment();
        PaymentAttempt targetAttempt = awaitingWechatAttempt();
        Payment crossTenantPayment = new Payment(
                2002L,
                "P2002",
                2L,
                2L,
                "BILL",
                "200",
                new BigDecimal("88.50"),
                "CNY",
                PaymentStatus.PENDING,
                NOW.plusSeconds(900),
                "bill:200:payment",
                null,
                0L,
                NOW,
                NOW
        );
        PaymentAttempt crossTenantAttempt = new PaymentAttempt(
                3002L,
                2L,
                2002L,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-direct",
                "WP2002",
                null,
                PaymentAttemptStatus.AWAITING_PAYMENT,
                null,
                null,
                null,
                0L,
                NOW,
                NOW
        );
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(target));
        when(attempts.findById(1L, 2001L)).thenReturn(Optional.of(targetAttempt));
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.query(any())).thenReturn(new PaymentTransactionSnapshot(
                PaymentChannel.WECHAT_JSAPI,
                "WP2002",
                "4200000002",
                new BigDecimal("88.50"),
                "CNY",
                true
        ));
        lenient().when(attempts.findByMerchantTradeNo(PaymentChannel.WECHAT_JSAPI, "WP2002"))
                .thenReturn(Optional.of(crossTenantAttempt));
        lenient().when(payments.findById(2L, 2002L)).thenReturn(Optional.of(crossTenantPayment));

        assertThatThrownBy(() -> service.reconcile(new ReconcilePaymentCommand(1L, 1L, 1001L, 2001L)))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_NOTIFICATION_INVALID");

        verify(attempts, never()).save(any());
        verify(attempts, never()).findByMerchantTradeNo(any(), any());
        verify(payments, never()).save(any());
        verify(events, never()).publishAfterCommit(any(), any());
    }

    @Test
    void closeReconcilesProviderPaidRaceThroughVerifiedSuccessHandling() {
        Payment pending = pendingPayment();
        PaymentAttempt attempt = awaitingWechatAttempt();
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pending));
        when(attempts.findByPaymentId(1L, 1001L)).thenReturn(List.of(attempt));
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        doThrow(PaymentException.channelUnavailable()).when(wechatChannel).close(any());
        when(wechatChannel.query(any())).thenReturn(new PaymentTransactionSnapshot(
                PaymentChannel.WECHAT_JSAPI,
                "WP2001",
                "4200000001",
                new BigDecimal("88.50"),
                "CNY",
                true
        ));
        when(attempts.findByMerchantTradeNo(PaymentChannel.WECHAT_JSAPI, "WP2001"))
                .thenReturn(Optional.of(attempt));
        when(callbackRecords.existsByProviderEventId(
                eq(1L), eq(PaymentChannel.WECHAT_JSAPI), any(String.class)
        )).thenReturn(false);
        when(callbackRecords.insertIfAbsent(any())).thenReturn(true);

        PaymentView result = service.close(new ClosePaymentCommand(1L, 1L, 1001L));

        assertThat(result.status()).isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(savedAttempts.get(2001L).status()).isEqualTo(PaymentAttemptStatus.SUCCEEDED);
        verify(wechatChannel).query(any());
        verify(payments).save(any(Payment.class));
        verify(events).publishAfterCommit(any(PaymentSucceeded.class), any());
    }

    @Test
    void closeRejectsPaymentFromDifferentSourceApp() {
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment(2L)));

        assertThatThrownBy(() -> service.close(new ClosePaymentCommand(1L, 1L, 1001L)))
                .isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_NOT_FOUND");

        verifyNoInteractions(attempts, registry, events);
    }

    @Test
    void retryAfterAChannelStartFailureReusesTheExistingMerchantTradeNumber() {
        List<PaymentAttempt> persistedAttempts = new ArrayList<>();
        ArgumentCaptor<PaymentChannelStartRequest> requestCaptor = ArgumentCaptor.forClass(PaymentChannelStartRequest.class);
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment()));
        when(attempts.findByPaymentId(1L, 1001L)).thenAnswer(invocation -> List.copyOf(persistedAttempts));
        when(attempts.findById(any(), any())).thenAnswer(invocation -> persistedAttempts.stream()
                .filter(attempt -> attempt.id().equals(invocation.getArgument(1)))
                .findFirst());
        doAnswer(invocation -> {
            PaymentAttempt saved = invocation.getArgument(0);
            persistedAttempts.removeIf(attempt -> attempt.id().equals(saved.id()));
            persistedAttempts.add(saved);
            return null;
        }).when(attempts).save(any(PaymentAttempt.class));
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.start(any()))
                .thenThrow(new IllegalStateException("network timeout"))
                .thenReturn(new PaymentChannelStartResult(PaymentAttemptStatus.AWAITING_PAYMENT, launch));

        assertThatThrownBy(() -> service.start(new StartPaymentAttemptCommand(
                1L, 1L, 1001L, PaymentChannel.WECHAT_JSAPI, "wechat-direct", "Payment P1001", null
        ))).isInstanceOf(PaymentException.class)
                .extracting(error -> ((PaymentException) error).errorCode())
                .isEqualTo("PAYMENT_CHANNEL_UNAVAILABLE");

        service.start(new StartPaymentAttemptCommand(
                1L, 1L, 1001L, PaymentChannel.WECHAT_JSAPI, "wechat-direct", "Payment P1001", null
        ));

        verify(wechatChannel, times(2)).start(requestCaptor.capture());
        assertThat(requestCaptor.getAllValues())
                .extracting(PaymentChannelStartRequest::merchantTradeNo)
                .containsExactly("WP5001", "WP5001");
        assertThat(persistedAttempts)
                .singleElement()
                .extracting(PaymentAttempt::status)
                .isEqualTo(PaymentAttemptStatus.AWAITING_PAYMENT);
    }

    @Test
    void successEventIsPublishedOnlyAfterCommit() {
        stubSuccessfulWechatNotification();
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.handleNotification(PaymentChannel.WECHAT_JSAPI, rawNotification());

            verify(events, never()).publishAfterCommit(any(), any());

            TransactionSynchronizationUtils.triggerAfterCommit();

            verify(events, times(1)).publishAfterCommit(any(PaymentSucceeded.class), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void successEventIsNotPublishedWhenTransactionRollsBack() {
        stubSuccessfulWechatNotification();
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.handleNotification(PaymentChannel.WECHAT_JSAPI, rawNotification());

            TransactionSynchronizationManager.getSynchronizations().forEach(
                    synchronization -> synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK)
            );

            verify(events, never()).publishAfterCommit(any(), any());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void wechatSuccessNotificationWritesInfoLogWithoutRawPayload(CapturedOutput output) {
        stubSuccessfulWechatNotification();

        service.handleNotification(PaymentChannel.WECHAT_JSAPI, rawNotification());

        assertThat(output.getOut())
                .contains("wechat payment success notification verified")
                .contains("merchantTradeNo=WP2001")
                .contains("providerTransactionId=4200000001")
                .contains("providerEventId=WX-EVENT-2001")
                .contains("amount=88.50")
                .contains("currency=CNY")
                .contains("wechat payment success notification applied")
                .contains("tenantId=1")
                .contains("paymentId=1001")
                .contains("paymentNotificationApplied")
                .contains("channel=WECHAT_JSAPI")
                .contains("callbackRecordId=5001")
                .contains("paymentStatus=SUCCEEDED")
                .doesNotContain("encrypted")
                .doesNotContain("payload");
    }

    private void stubSuccessfulWechatNotification() {
        when(registry.require(PaymentChannel.WECHAT_JSAPI)).thenReturn(wechatChannel);
        when(wechatChannel.verifyAndParse(rawNotification())).thenReturn(verifiedNotification());
        when(attempts.findByMerchantTradeNo(PaymentChannel.WECHAT_JSAPI, "WP2001"))
                .thenReturn(Optional.of(awaitingWechatAttempt()));
        when(payments.findById(1L, 1001L)).thenReturn(Optional.of(pendingPayment()));
        when(callbackRecords.existsByProviderEventId(1L, PaymentChannel.WECHAT_JSAPI, "WX-EVENT-2001"))
                .thenReturn(false);
        when(callbackRecords.insertIfAbsent(any())).thenReturn(true);
    }

    private static void assertPaymentEventContext(EventContext context) {
        assertPaymentEventContext(context, new AppContext(1L, "app-one", "App One", 0L));
    }

    private static void assertPaymentEventContext(EventContext context, AppContext appContext) {
        assertThat(context.values())
                .containsEntry("tenantId", "1")
                .containsEntry("sourceAppId", appContext.appId().toString())
                .containsEntry("sourceAppCode", appContext.appCode())
                .containsEntry("sourceAppName", appContext.appName())
                .containsEntry("sourceAppVersion", Long.toString(appContext.appVersion()));
    }

    private static Payment pendingPayment() {
        return pendingPayment(1L);
    }

    private static Payment pendingPayment(Long sourceAppId) {
        return new Payment(
                1001L,
                "P1001",
                1L,
                sourceAppId,
                "BILL",
                "100",
                new BigDecimal("88.50"),
                "CNY",
                PaymentStatus.PENDING,
                NOW.plusSeconds(900),
                "bill:100:payment",
                null,
                0L,
                NOW,
                NOW
        );
    }

    private static PaymentAttempt awaitingWechatAttempt() {
        return new PaymentAttempt(
                2001L,
                1L,
                1001L,
                PaymentChannel.WECHAT_JSAPI,
                "wechat-direct",
                "WP2001",
                null,
                PaymentAttemptStatus.AWAITING_PAYMENT,
                null,
                null,
                null,
                0L,
                NOW,
                NOW
        );
    }

    private static PaymentAttempt waitingManualAttempt() {
        return new PaymentAttempt(
                2001L,
                1L,
                1001L,
                PaymentChannel.MANUAL_TRANSFER,
                "manual-transfer",
                "WP2001",
                null,
                PaymentAttemptStatus.WAITING_MANUAL_CONFIRMATION,
                null,
                null,
                null,
                0L,
                NOW,
                NOW
        );
    }

    private static PaymentNotificationRequest rawNotification() {
        return new PaymentNotificationRequest(
                Map.of("Wechatpay-Signature", "signature"),
                "{\"encrypted\":\"payload\"}"
        );
    }

    private static VerifiedPaymentNotification verifiedNotification() {
        return new VerifiedPaymentNotification(
                PaymentChannel.WECHAT_JSAPI,
                "WX-EVENT-2001",
                "WP2001",
                "4200000001",
                new BigDecimal("88.50"),
                "CNY"
        );
    }

    private static void assertTransactionSuspended(Method method) {
        Transactional transactional = method.getAnnotation(Transactional.class);
        assertThat(transactional).as(method.getName()).isNotNull();
        assertThat(transactional.propagation()).as(method.getName()).isEqualTo(Propagation.NOT_SUPPORTED);
    }
}
