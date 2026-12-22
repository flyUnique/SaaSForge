package io.saasforge.payment.application;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.payment.domain.Payment;
import io.saasforge.payment.domain.PaymentAttempt;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentCallbackRecord;
import io.saasforge.payment.domain.PaymentCallbackRecordResult;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.domain.PaymentStatus;
import io.saasforge.payment.domain.PaymentSucceeded;
import io.saasforge.payment.port.PaymentAttemptRepository;
import io.saasforge.payment.port.PaymentCallbackRecordRepository;
import io.saasforge.payment.port.PaymentChannelCloseRequest;
import io.saasforge.payment.port.PaymentChannelPort;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.payment.port.PaymentChannelStartRequest;
import io.saasforge.payment.port.PaymentChannelStartResult;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.payment.port.PaymentRepository;
import io.saasforge.payment.port.PaymentTransactionSnapshot;
import io.saasforge.payment.port.VerifiedPaymentNotification;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

public class PaymentApplicationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentApplicationService.class);
    private static final String START_FAILURE_CODE = "PAYMENT_CHANNEL_START_FAILED";

    private final PaymentRepository payments;
    private final PaymentAttemptRepository attempts;
    private final PaymentCallbackRecordRepository callbackRecords;
    private final PaymentChannelRegistry channelRegistry;
    private final EventPublisher events;
    private final AppContextResolver appContextResolver;
    private final TransactionOperations notificationVerification;
    private final TransactionOperations successTransactions;
    private final LongSupplier idGenerator;
    private final Clock clock;

    public PaymentApplicationService(
            PaymentRepository payments,
            PaymentAttemptRepository attempts,
            PaymentCallbackRecordRepository callbackRecords,
            PaymentChannelRegistry channelRegistry,
            EventPublisher events,
            AppContextResolver appContextResolver,
            TransactionOperations notificationVerification,
            TransactionOperations successTransactions,
            LongSupplier idGenerator,
            Clock clock
    ) {
        this.payments = Objects.requireNonNull(payments, "payments must not be null");
        this.attempts = Objects.requireNonNull(attempts, "attempts must not be null");
        this.callbackRecords = Objects.requireNonNull(callbackRecords, "callbackRecords must not be null");
        this.channelRegistry = Objects.requireNonNull(channelRegistry, "channelRegistry must not be null");
        this.events = Objects.requireNonNull(events, "events must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
        this.notificationVerification = Objects.requireNonNull(notificationVerification, "notificationVerification must not be null");
        this.successTransactions = Objects.requireNonNull(successTransactions, "successTransactions must not be null");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Transactional
    public PaymentView create(CreatePaymentCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        return payments.findByIdempotencyKey(command.tenantId(), command.sourceAppId(), command.idempotencyKey())
                .map(payment -> PaymentView.from(payment, true))
                .orElseGet(() -> createNewPayment(command));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED, noRollbackFor = PaymentException.class)
    public PaymentChannelStartResult start(StartPaymentAttemptCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Payment payment = requirePayment(command.tenantId(), command.sourceAppId(), command.paymentId());
        requirePending(payment);
        PaymentChannelPort channel = channelRegistry.require(command.channel());
        Instant now = clock.instant();
        StartPreparation preparation = channel.resumesOriginalStart()
                ? successTransactions.execute(status -> {
                    Payment locked = lockPayment(payment);
                    requirePending(locked);
                    var prepared = prepareStart(locked, command, now, true);
                    if (!prepared.resume()) {
                        channel.reserveStart(startRequest(locked, prepared.attempt(), command), prepared.newAttempt());
                    }
                    return prepared;
                })
                : prepareStart(payment, command, now, false);
        PaymentAttempt initiating = preparation.attempt();
        var request = startRequest(payment, initiating, command);

        PaymentChannelStartResult result;
        try {
            LOGGER.info(
                    "paymentAttemptStartRequested tenantId={} paymentId={} attemptId={} channel={} merchantProfileCode={} traceId={}",
                    payment.tenantId(),
                    payment.id(),
                    initiating.id(),
                    initiating.channel(),
                    initiating.merchantProfileCode(),
                    TraceContext.currentTraceId()
            );
            if (command.channel() == PaymentChannel.WECHAT_JSAPI) {
                LOGGER.info(
                        "wechat payment start requested tenantId={} paymentId={} attemptId={} merchantTradeNo={} amount={} currency={}",
                        payment.tenantId(),
                        payment.id(),
                        initiating.id(),
                        initiating.merchantTradeNo(),
                        payment.amount(),
                        payment.currency()
                );
            }
            result = preparation.resume() ? channel.recoverStart(request) : channel.start(request);
        } catch (RuntimeException exception) {
            if (preparation.resume()) throw exception;
            if (exception instanceof PaymentException paymentFailure
                    && PaymentException.PROVIDER_RESULT_UNKNOWN.equals(paymentFailure.errorCode())) {
                throw paymentFailure;
            }
            if (channel.resumesOriginalStart()) {
                successTransactions.executeWithoutResult(status -> {
                    Payment locked = lockPayment(payment);
                    var original = reloadAttempt(initiating);
                    if (locked.status() == PaymentStatus.PENDING && original.status() == PaymentAttemptStatus.INITIATING
                            && channel.mayFailStart(request)) attempts.save(original.fail(START_FAILURE_CODE, now));
                });
            } else {
                attempts.save(initiating.fail(START_FAILURE_CODE, now));
            }
            LOGGER.warn(
                    "paymentAttemptStartFailed tenantId={} paymentId={} attemptId={} channel={} errorType={} traceId={}",
                    payment.tenantId(),
                    payment.id(),
                    initiating.id(),
                    initiating.channel(),
                    exception.getClass().getSimpleName(),
                    TraceContext.currentTraceId()
            );
            throw PaymentException.channelUnavailable();
        }
        if (channel.resumesOriginalStart()) {
            successTransactions.executeWithoutResult(status -> {
                requirePending(lockPayment(payment));
                var original = reloadAttempt(initiating);
                if (original.status() == PaymentAttemptStatus.INITIATING) {
                    attempts.save(applyStartResult(original, result.attemptStatus(), now));
                }
            });
        } else {
            attempts.save(applyStartResult(initiating, result.attemptStatus(), now));
        }
        LOGGER.info(
                "paymentAttemptStartCompleted tenantId={} paymentId={} attemptId={} channel={} attemptStatus={} traceId={}",
                payment.tenantId(),
                payment.id(),
                initiating.id(),
                initiating.channel(),
                result.attemptStatus(),
                TraceContext.currentTraceId()
        );
        if (command.channel() == PaymentChannel.WECHAT_JSAPI) {
            LOGGER.info(
                    "wechat payment start accepted tenantId={} paymentId={} attemptId={} merchantTradeNo={} attemptStatus={}",
                    payment.tenantId(),
                    payment.id(),
                    initiating.id(),
                    initiating.merchantTradeNo(),
                    result.attemptStatus()
            );
        }
        return new PaymentChannelStartResult(initiating.id(), result.attemptStatus(), result.launch());
    }

    @Transactional(propagation = Propagation.SUPPORTS)
    public PaymentView handleNotification(PaymentChannel channel, PaymentNotificationRequest request) {
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(request, "request must not be null");
        PaymentChannelPort paymentChannel = channelRegistry.require(channel);
        VerifiedPaymentNotification verified = notificationVerification.execute(
                status -> verifyNotification(paymentChannel, request)
        );
        if (verified.channel() != channel) {
            throw PaymentException.notificationInvalid();
        }
        if (channel == PaymentChannel.WECHAT_JSAPI) {
            LOGGER.info(
                    "wechat payment success notification verified merchantTradeNo={} providerTransactionId={} providerEventId={} amount={} currency={}",
                    verified.merchantTradeNo(),
                    verified.providerTransactionId(),
                    verified.providerEventId(),
                    verified.amount(),
                    verified.currency()
            );
        }
        return applyVerifiedSuccess(verified, sha256(request.rawBody()));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PaymentView reconcile(ReconcilePaymentCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Payment payment = requirePayment(command.tenantId(), command.sourceAppId(), command.paymentId());
        PaymentAttempt attempt = requireAttempt(command.tenantId(), command.attemptId());
        requireAttemptForPayment(payment, attempt);
        return reconcile(payment, attempt, channelRegistry.require(attempt.channel()));
    }

    private PaymentView reconcile(Payment payment, PaymentAttempt attempt, PaymentChannelPort channel) {
        PaymentTransactionSnapshot snapshot = channel.query(new PaymentChannelQuery(
                payment.tenantId(),
                payment.sourceAppId(),
                payment.id(),
                attempt.id(),
                attempt.merchantTradeNo()
        ));
        if (snapshot.channel() != attempt.channel()
                || !snapshot.merchantTradeNo().equals(attempt.merchantTradeNo())) {
            throw PaymentException.notificationInvalid();
        }
        if (snapshot.closed()) {
            if (payment.amount().compareTo(snapshot.amount()) != 0 || !payment.currency().equals(snapshot.currency())) {
                throw PaymentException.notificationAmountMismatch();
            }
            return closeOriginalAttempt(payment, attempt, clock.instant());
        }
        if (!snapshot.succeeded()) {
            return PaymentView.from(payment, false);
        }
        if (snapshot.providerTransactionId() == null) {
            throw PaymentException.notificationInvalid();
        }
        String providerEventId = "QUERY:" + snapshot.channel() + ":" + snapshot.merchantTradeNo()
                + ":" + snapshot.providerTransactionId();
        return applyVerifiedSuccess(new VerifiedPaymentNotification(
                snapshot.channel(),
                providerEventId,
                snapshot.merchantTradeNo(),
                snapshot.providerTransactionId(),
                snapshot.amount(),
                snapshot.currency()
        ), sha256(providerEventId));
    }

    @Transactional
    public PaymentView confirmManual(ConfirmManualPaymentCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Payment payment = requirePayment(command.tenantId(), command.sourceAppId(), command.paymentId());
        PaymentAttempt attempt = requireAttempt(command.tenantId(), command.attemptId());
        requireAttemptForPayment(payment, attempt);
        if (attempt.channel() != PaymentChannel.MANUAL_TRANSFER) {
            throw PaymentException.manualConfirmationInvalid();
        }
        if (attempt.status() == PaymentAttemptStatus.SUCCEEDED) {
            return PaymentView.from(payment, false);
        }
        if (attempt.status() != PaymentAttemptStatus.WAITING_MANUAL_CONFIRMATION) {
            throw PaymentException.manualConfirmationInvalid();
        }
        String providerEventId = "MANUAL:" + attempt.id() + ":" + command.providerTransactionId();
        return applyVerifiedSuccess(new VerifiedPaymentNotification(
                PaymentChannel.MANUAL_TRANSFER,
                providerEventId,
                attempt.merchantTradeNo(),
                command.providerTransactionId(),
                payment.amount(),
                payment.currency()
        ), sha256(providerEventId));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PaymentView close(ClosePaymentCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Payment payment = requirePayment(command.tenantId(), command.sourceAppId(), command.paymentId());
        if (payment.status() == PaymentStatus.CLOSED) {
            throw PaymentException.alreadyClosed();
        }
        requirePending(payment);
        Instant now = clock.instant();
        List<PaymentAttempt> paymentAttempts = attempts.findByPaymentId(payment.tenantId(), payment.id());
        for (PaymentAttempt attempt : paymentAttempts) {
            if (isActive(attempt.status())) {
                PaymentChannelPort channel = channelRegistry.require(attempt.channel());
                PaymentChannelCloseRequest closeRequest = new PaymentChannelCloseRequest(
                        payment.tenantId(),
                        payment.sourceAppId(),
                        payment.id(),
                        attempt.id(),
                        attempt.merchantTradeNo()
                );
                try {
                    channel.close(closeRequest);
                } catch (PaymentException closeFailure) {
                    PaymentView reconciliation = reconcile(payment, attempt, channel);
                    if (reconciliation.status() != PaymentStatus.PENDING) return reconciliation;
                    if (reloadAttempt(attempt).status() == PaymentAttemptStatus.CLOSED) continue;
                    throw closeFailure;
                }
                var closedAttempt = closeOriginalAttempt(payment, attempt, now);
                if (closedAttempt.status() != PaymentStatus.PENDING) return closedAttempt;
            }
        }
        return successTransactions.execute(status -> closeIfAllAttemptsTerminal(lockPayment(payment), now));
    }

    private PaymentView closeOriginalAttempt(Payment payment, PaymentAttempt attempt, Instant now) {
        return successTransactions.execute(status -> {
            Payment locked = lockPayment(payment);
            if (locked.status() != PaymentStatus.PENDING) return PaymentView.from(locked, false);
            PaymentAttempt current = reloadAttempt(attempt);
            requireAttemptForPayment(locked, current);
            if (isActive(current.status())) attempts.save(current.close(now));
            return closeIfAllAttemptsTerminal(locked, now);
        });
    }

    private Payment lockPayment(Payment payment) {
        Payment locked = payments.findByIdForUpdate(payment.tenantId(), payment.id()).orElseThrow(PaymentException::notFound);
        if (!payment.sourceAppId().equals(locked.sourceAppId())) throw PaymentException.notFound();
        return locked;
    }

    private PaymentView closeIfAllAttemptsTerminal(Payment payment, Instant now) {
        if (payment.status() != PaymentStatus.PENDING || attempts.findByPaymentId(payment.tenantId(), payment.id()).stream()
                .anyMatch(attempt -> isActive(attempt.status()))) return PaymentView.from(payment, false);
        Payment closed = payment.close(now);
        payments.save(closed);
        LOGGER.info(
                "paymentClosed tenantId={} paymentId={} bizType={} bizId={} status={} traceId={}",
                closed.tenantId(),
                closed.id(),
                closed.bizType(),
                closed.bizId(),
                closed.status(),
                TraceContext.currentTraceId()
        );
        return PaymentView.from(closed, false);
    }

    private PaymentView createNewPayment(CreatePaymentCommand command) {
        long paymentId = idGenerator.getAsLong();
        Instant now = clock.instant();
        Payment payment = new Payment(
                paymentId,
                "P" + paymentId,
                command.tenantId(),
                command.sourceAppId(),
                command.bizType(),
                command.bizId(),
                command.amount(),
                command.currency(),
                PaymentStatus.PENDING,
                command.expiresAt(),
                command.idempotencyKey(),
                null,
                0L,
                now,
                now
        );
        if (payments.insertIfAbsent(payment)) {
            LOGGER.info(
                    "paymentCreated tenantId={} sourceAppId={} paymentId={} bizType={} bizId={} status={} expiresAt={} traceId={}",
                    payment.tenantId(),
                    payment.sourceAppId(),
                    payment.id(),
                    payment.bizType(),
                    payment.bizId(),
                    payment.status(),
                    payment.expiresAt(),
                    TraceContext.currentTraceId()
            );
            return PaymentView.from(payment, false);
        }
        return payments.findByIdempotencyKey(command.tenantId(), command.sourceAppId(), command.idempotencyKey())
                .map(existing -> PaymentView.from(existing, true))
                .orElseThrow(PaymentException::idempotencyConflict);
    }

    private VerifiedPaymentNotification verifyNotification(
            PaymentChannelPort paymentChannel,
            PaymentNotificationRequest request
    ) {
        try {
            return paymentChannel.verifyAndParse(request);
        } catch (PaymentException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw PaymentException.notificationInvalid();
        }
    }

    private PaymentView applyVerifiedSuccess(VerifiedPaymentNotification notification, String payloadFingerprint) {
        return successTransactions.execute(status -> confirmVerifiedSuccess(notification, payloadFingerprint));
    }

    private PaymentView confirmVerifiedSuccess(VerifiedPaymentNotification notification, String payloadFingerprint) {
        PaymentAttempt attempt = attempts.findByMerchantTradeNo(notification.channel(), notification.merchantTradeNo())
                .orElseThrow(PaymentException::notificationInvalid);
        Payment payment = payments.findByIdForUpdate(attempt.tenantId(), attempt.paymentId())
                .orElseThrow(PaymentException::notificationInvalid);
        // A concurrent callback may have completed this attempt while we waited for the payment lock.
        attempt = attempts.findByMerchantTradeNo(notification.channel(), notification.merchantTradeNo())
                .orElseThrow(PaymentException::notificationInvalid);
        requireAttemptForPayment(payment, attempt);
        if (callbackRecords.existsByProviderEventId(payment.tenantId(), notification.channel(), notification.providerEventId())) {
            logDuplicateNotification(payment, attempt, notification);
            return PaymentView.from(reloadPayment(payment), false);
        }
        requireVerifiedMatch(payment, attempt, notification);
        Instant now = clock.instant();
        PaymentCallbackRecord callbackRecord = new PaymentCallbackRecord(
                idGenerator.getAsLong(),
                payment.tenantId(),
                payment.id(),
                attempt.id(),
                notification.channel(),
                notification.providerEventId(),
                payloadFingerprint,
                PaymentCallbackRecordResult.ACCEPTED,
                0L,
                now,
                now
        );
        if (!callbackRecords.insertIfAbsent(callbackRecord)) {
            logDuplicateNotification(payment, attempt, notification);
            return PaymentView.from(reloadPayment(payment), false);
        }

        PaymentAttempt succeededAttempt = transitionAttemptToSucceeded(attempt, notification.providerTransactionId(), now);
        if (succeededAttempt != attempt) {
            attempts.save(succeededAttempt);
        }
        if (payment.status() == PaymentStatus.SUCCEEDED) {
            logNotificationApplied(payment, succeededAttempt, notification, callbackRecord);
            return PaymentView.from(payment, false);
        }
        requirePending(payment);
        Payment succeededPayment = payment.markSucceeded(now);
        payments.save(succeededPayment);
        if (notification.channel() == PaymentChannel.WECHAT_JSAPI) {
            LOGGER.info(
                    "wechat payment success notification applied tenantId={} paymentId={} attemptId={} merchantTradeNo={} paymentStatus={}",
                    payment.tenantId(),
                    payment.id(),
                    attempt.id(),
                    attempt.merchantTradeNo(),
                    succeededPayment.status()
            );
        }
        logNotificationApplied(succeededPayment, succeededAttempt, notification, callbackRecord);
        publishSuccessAfterCommit(succeededPayment);
        return PaymentView.from(succeededPayment, false);
    }

    private static void logDuplicateNotification(
            Payment payment,
            PaymentAttempt attempt,
            VerifiedPaymentNotification notification
    ) {
        LOGGER.info(
                "paymentNotificationDuplicate tenantId={} paymentId={} attemptId={} channel={} traceId={}",
                payment.tenantId(),
                payment.id(),
                attempt.id(),
                notification.channel(),
                TraceContext.currentTraceId()
        );
    }

    private static void logNotificationApplied(
            Payment payment,
            PaymentAttempt attempt,
            VerifiedPaymentNotification notification,
            PaymentCallbackRecord callbackRecord
    ) {
        LOGGER.info(
                "paymentNotificationApplied tenantId={} paymentId={} attemptId={} channel={} status={} callbackRecordId={} traceId={}",
                payment.tenantId(),
                payment.id(),
                attempt.id(),
                notification.channel(),
                payment.status(),
                callbackRecord.id(),
                TraceContext.currentTraceId()
        );
    }

    private static PaymentChannelStartRequest startRequest(Payment payment, PaymentAttempt attempt,
            StartPaymentAttemptCommand command) {
        return new PaymentChannelStartRequest(payment.tenantId(), payment.sourceAppId(), payment.id(), attempt.id(),
                attempt.merchantTradeNo(), payment.amount(), payment.currency(), command.description(), payment.expiresAt(),
                command.payerReference());
    }

    private record StartPreparation(PaymentAttempt attempt, boolean resume, boolean newAttempt) { }

    private StartPreparation prepareStart(Payment payment, StartPaymentAttemptCommand command, Instant now, boolean resume) {
        if (resume) {
            var active = attempts.findByPaymentId(payment.tenantId(), payment.id()).stream()
                    .filter(attempt -> attempt.channel() == command.channel() && isActive(attempt.status()))
                    .toList();
            if (!active.isEmpty()) {
                if (active.size() != 1 || !Objects.equals(active.getFirst().merchantProfileCode(), command.merchantProfileCode())) {
                    throw PaymentException.providerResultUnknown();
                }
                return new StartPreparation(active.getFirst(), true, false);
            }
        }
        var retry = retryableAttempt(payment, command, now);
        var initiating = retry.orElseGet(() -> newInitiatingAttempt(payment, command, now));
        attempts.save(initiating);
        return new StartPreparation(reloadAttempt(initiating), false, retry.isEmpty());
    }

    private Optional<PaymentAttempt> retryableAttempt(Payment payment, StartPaymentAttemptCommand command, Instant now) {
        return attempts.findByPaymentId(payment.tenantId(), payment.id()).stream()
                .filter(attempt -> attempt.channel() == command.channel())
                .filter(attempt -> attempt.status() == PaymentAttemptStatus.FAILED)
                .filter(attempt -> START_FAILURE_CODE.equals(attempt.failureCode()))
                .max(Comparator.comparing(PaymentAttempt::createdAt))
                .map(attempt -> attempt.retry(now));
    }

    private PaymentAttempt newInitiatingAttempt(Payment payment, StartPaymentAttemptCommand command, Instant now) {
        long attemptId = idGenerator.getAsLong();
        return new PaymentAttempt(
                attemptId,
                payment.tenantId(),
                payment.id(),
                command.channel(),
                command.merchantProfileCode(),
                "WP" + attemptId,
                null,
                PaymentAttemptStatus.INITIATING,
                null,
                null,
                null,
                0L,
                now,
                now
        );
    }

    private void publishSuccessAfterCommit(Payment succeededPayment) {
        Runnable publication = () -> events.publishAfterCommit(
                PaymentSucceeded.from(succeededPayment),
                paymentEventContext(succeededPayment)
        );
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            publication.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                publication.run();
            }
        });
    }

    private EventContext paymentEventContext(Payment payment) {
        return new StandardEventContext(
                payment.tenantId(),
                appContextResolver.requireAppContext(payment.sourceAppId()),
                TraceContext.currentTraceId()
        ).toEventContext();
    }

    private static PaymentAttempt applyStartResult(
            PaymentAttempt initiating,
            PaymentAttemptStatus status,
            Instant now
    ) {
        return switch (Objects.requireNonNull(status, "attemptStatus must not be null")) {
            case AWAITING_PAYMENT -> initiating.awaitingPayment(now);
            case WAITING_MANUAL_CONFIRMATION -> initiating.waitingManualConfirmation(now);
            default -> throw PaymentException.channelUnavailable();
        };
    }

    private static PaymentAttempt transitionAttemptToSucceeded(
            PaymentAttempt attempt,
            String providerTransactionId,
            Instant now
    ) {
        if (attempt.status() == PaymentAttemptStatus.SUCCEEDED) {
            return attempt;
        }
        if (!isActive(attempt.status())) {
            throw PaymentException.notificationInvalid();
        }
        return attempt.succeed(providerTransactionId, now);
    }

    private static void requireVerifiedMatch(
            Payment payment,
            PaymentAttempt attempt,
            VerifiedPaymentNotification notification
    ) {
        if (attempt.channel() != notification.channel()
                || !attempt.merchantTradeNo().equals(notification.merchantTradeNo())) {
            throw PaymentException.notificationInvalid();
        }
        if (payment.amount().compareTo(notification.amount()) != 0
                || !payment.currency().equals(notification.currency())) {
            throw PaymentException.notificationAmountMismatch();
        }
    }

    private static void requireAttemptForPayment(Payment payment, PaymentAttempt attempt) {
        if (!payment.tenantId().equals(attempt.tenantId()) || !payment.id().equals(attempt.paymentId())) {
            throw PaymentException.notFound();
        }
    }

    private Payment requirePayment(Long tenantId, Long paymentId) {
        return payments.findById(tenantId, paymentId).orElseThrow(PaymentException::notFound);
    }

    private Payment requirePayment(Long tenantId, Long sourceAppId, Long paymentId) {
        Payment payment = requirePayment(tenantId, paymentId);
        if (!payment.sourceAppId().equals(sourceAppId)) {
            throw PaymentException.notFound();
        }
        return payment;
    }

    private Payment reloadPayment(Payment payment) {
        return requirePayment(payment.tenantId(), payment.id());
    }

    private PaymentAttempt requireAttempt(Long tenantId, Long attemptId) {
        return attempts.findById(tenantId, attemptId).orElseThrow(PaymentException::notFound);
    }

    private PaymentAttempt reloadAttempt(PaymentAttempt attempt) {
        return requireAttempt(attempt.tenantId(), attempt.id());
    }

    private static void requirePending(Payment payment) {
        if (payment.status() == PaymentStatus.CLOSED) {
            throw PaymentException.alreadyClosed();
        }
        if (payment.status() != PaymentStatus.PENDING) {
            throw PaymentException.notPending();
        }
    }

    private static boolean isActive(PaymentAttemptStatus status) {
        return status == PaymentAttemptStatus.INITIATING
                || status == PaymentAttemptStatus.AWAITING_PAYMENT
                || status == PaymentAttemptStatus.WAITING_MANUAL_CONFIRMATION;
    }

    private static String sha256(String value) {
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }
}
