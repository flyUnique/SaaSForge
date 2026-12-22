package io.saasforge.messaging.core;

import io.saasforge.messaging.port.MessageIdGenerator;
import io.saasforge.messaging.port.MessageOutboxRepository;
import io.saasforge.messaging.port.MessageOutboxWakeup;
import io.saasforge.messaging.port.MessagePublishFailureHandler;
import io.saasforge.messaging.port.MessagePublisher;
import io.saasforge.messaging.port.MessageTargetSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Clock;
import java.util.Objects;
import java.util.function.Supplier;

public final class DefaultMessagePublisher implements MessagePublisher {
    private static final Logger log=LoggerFactory.getLogger(DefaultMessagePublisher.class);
    private final MessagingTargetResolver targets;
    private final MessageTargetSender sender;
    private final MessageOutboxRepository outbox;
    private final MessageIdGenerator ids;
    private final Clock clock;
    private final MessagePublishFailureHandler failures;
    private final int maxAttempts;
    private final TransactionOperations newAdmissionTransaction;
    private final Supplier<MessageOutboxWakeup> wakeups;
    private final MessageMetrics metrics;
    private final java.util.function.Consumer<Runnable> brokerNetworkBoundary;

    /** Production supplies REQUIRES_NEW operations; a caller's active admission transaction is joined directly. */
    public DefaultMessagePublisher(MessagingTargetResolver targets, MessageTargetSender sender, MessageOutboxRepository outbox,
            MessageIdGenerator ids, Clock clock, TransactionOperations newAdmissionTransaction) {
        this(targets,sender,outbox,ids,clock,MessagePublishFailureHandler.noOp(),10,newAdmissionTransaction,() -> null,MessageMetrics.noop());
    }
    public DefaultMessagePublisher(MessagingTargetResolver targets, MessageTargetSender sender, MessageOutboxRepository outbox,
            MessageIdGenerator ids, Clock clock, MessagePublishFailureHandler failures, int maxAttempts,
            TransactionOperations newAdmissionTransaction, Supplier<MessageOutboxWakeup> wakeups, MessageMetrics metrics) {
        this(targets, sender, outbox, ids, clock, failures, maxAttempts, newAdmissionTransaction, wakeups, metrics, Runnable::run);
    }

    public DefaultMessagePublisher(MessagingTargetResolver targets, MessageTargetSender sender, MessageOutboxRepository outbox,
            MessageIdGenerator ids, Clock clock, MessagePublishFailureHandler failures, int maxAttempts,
            TransactionOperations newAdmissionTransaction, Supplier<MessageOutboxWakeup> wakeups, MessageMetrics metrics,
            java.util.function.Consumer<Runnable> brokerNetworkBoundary) {
        this.brokerNetworkBoundary=Objects.requireNonNull(brokerNetworkBoundary);
        this.targets=Objects.requireNonNull(targets,"target resolver required");
        this.sender=Objects.requireNonNull(sender,"target sender required");
        this.outbox=Objects.requireNonNull(outbox,"Outbox required");
        this.ids=Objects.requireNonNull(ids,"ID generator required");
        this.clock=Objects.requireNonNull(clock,"clock required");
        this.failures=Objects.requireNonNull(failures,"failure handler required");
        if (maxAttempts<1) throw new IllegalArgumentException("maxAttempts must be at least 1");
        this.maxAttempts=maxAttempts;
        this.newAdmissionTransaction=Objects.requireNonNull(newAdmissionTransaction,"REQUIRES_NEW admission transaction required");
        this.wakeups=Objects.requireNonNull(wakeups,"Outbox wakeup supplier required");
        this.metrics=Objects.requireNonNull(metrics,"metrics required");
    }
    @Override public MessageEnvelope publish(MessagePublishCommand command) { return publish(command,false,false); }
    @Override public MessageEnvelope publishAfterCommit(MessagePublishCommand command) { return publish(command,true,false); }
    @Override public MessageEnvelope publishRequired(MessagePublishCommand command) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("required message publication requires a transaction");
        return publish(command,false,true);
    }
    private MessageEnvelope publish(MessagePublishCommand command, boolean afterCommit, boolean required) {
        Objects.requireNonNull(command,"command required");
        boolean callerSynchronization=!afterCommit && TransactionSynchronizationManager.isSynchronizationActive();
        Admission accepted;
        if (!afterCommit && TransactionSynchronizationManager.isActualTransactionActive()) {
            accepted=admit(command,required,callerSynchronization);
        } else {
            accepted=Objects.requireNonNull(newAdmissionTransaction.execute(status -> admit(command,required,callerSynchronization)));
        }
        if (accepted.target().channel().publishMode()==MessagePublishMode.DIRECT && !callerSynchronization) {
            if (afterCommit) sendBestEffort(accepted); else sendDirect(accepted);
        }
        return accepted.envelope();
    }
    private Admission admit(MessagePublishCommand command, boolean required, boolean deferDirect) {
        var target=targets.resolve(command,command.targetSelector());
        var channel=target.channel();
        if (required && channel.publishMode()!=MessagePublishMode.RELIABLE_OUTBOX) throw new IllegalStateException("required message publication requires RELIABLE_OUTBOX");
        var envelope=command.toEnvelope(ids.nextId(),channel.brokerType(),clock.instant(),target.reference());
        var admitted=new Admission(target,envelope);
        if (channel.publishMode()==MessagePublishMode.RELIABLE_OUTBOX) {
            Long id=Objects.requireNonNull(outbox.insert(MessageOutboxMessage.pending(envelope,channel.destination(),clock.instant(),maxAttempts)));
            metrics.recordOutboxPublished(channel.channelCode(),channel.brokerType(),"success");
            log.info("messageEnqueued outboxId={} messageId={} channelCode={} brokerType={} publishMode={} messageKey={} tenantId={} sourceAppId={} traceId={}",
                    id,envelope.messageId(),channel.channelCode(),channel.brokerType(),channel.publishMode(),envelope.messageKey(),envelope.tenantId(),envelope.sourceAppId(),envelope.traceId());
            afterCommitOrNow(() -> { var wakeup=wakeups.get(); if (wakeup!=null) wakeup.wake(id); });
        } else if (deferDirect) {
            afterCommitOrNow(() -> sendBestEffort(admitted));
        }
        return admitted;
    }
    private static void afterCommitOrNow(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { action.run(); }
            });
        } else action.run();
    }
    private void sendDirect(Admission admitted) {
        var channel=admitted.target().channel();
        var envelope=admitted.envelope();
        try {
            brokerNetworkBoundary.accept(() -> sender.send(admitted.target(),envelope));
            metrics.recordOutboxPublished(channel.channelCode(),channel.brokerType(),"success");
            log.info("messagePublished messageId={} channelCode={} brokerType={} publishMode={} outcome=success messageKey={} tenantId={} sourceAppId={} traceId={}",
                    envelope.messageId(),channel.channelCode(),channel.brokerType(),channel.publishMode(),envelope.messageKey(),envelope.tenantId(),envelope.sourceAppId(),envelope.traceId());
        } catch (RuntimeException failure) {
            metrics.recordOutboxPublished(channel.channelCode(),channel.brokerType(),"failure");
            log.warn("messagePublished messageId={} channelCode={} brokerType={} publishMode={} outcome=failure errorType={} traceId={}",
                    envelope.messageId(),channel.channelCode(),channel.brokerType(),channel.publishMode(),failure.getClass().getName(),envelope.traceId());
            try { failures.handle(channel,envelope,failure); } catch (RuntimeException ignored) { /* Keep original delivery failure. */ }
            throw new MessageException("failed to publish message through broker "+channel.brokerType(),failure);
        }
    }
    private void sendBestEffort(Admission admitted) {
        try { sendDirect(admitted); } catch (MessageException ignored) { /* Best-effort DIRECT preserves its post-commit contract. */ }
    }
    private record Admission(ResolvedMessageTarget target, MessageEnvelope envelope) { }
}
