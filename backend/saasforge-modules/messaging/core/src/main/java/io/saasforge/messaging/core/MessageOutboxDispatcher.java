package io.saasforge.messaging.core;

import io.saasforge.messaging.port.BrokerMessageSender;
import io.saasforge.messaging.port.MessageOutboxRepository;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class MessageOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(MessageOutboxDispatcher.class);

    private final MessageOutboxRepository repository;
    private final MessagingTargetResolver targets;
    private final io.saasforge.messaging.port.MessageTargetSender sender;
    private final Duration retryDelay;
    private final Duration sendingLease;
    private final MessageMetrics metrics;

    public MessageOutboxDispatcher(
            MessageOutboxRepository repository,
            MessagingTargetResolver targets,
            io.saasforge.messaging.port.MessageTargetSender sender,
            Duration retryDelay
    ) {
        this(repository, targets, sender, retryDelay, Duration.ofMinutes(5));
    }

    public MessageOutboxDispatcher(
            MessageOutboxRepository repository,
            MessagingTargetResolver targets,
            io.saasforge.messaging.port.MessageTargetSender sender,
            Duration retryDelay,
            Duration sendingLease
    ) {
        this(repository, targets, sender, retryDelay, sendingLease, MessageMetrics.noop());
    }

    public MessageOutboxDispatcher(
            MessageOutboxRepository repository,
            MessagingTargetResolver targets,
            io.saasforge.messaging.port.MessageTargetSender sender,
            Duration retryDelay,
            Duration sendingLease,
            MessageMetrics metrics
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.targets = Objects.requireNonNull(targets);
        this.sender = Objects.requireNonNull(sender);
        this.retryDelay = requirePositive(retryDelay, "retryDelay");
        this.sendingLease = requirePositive(sendingLease, "sendingLease");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
    }

    public int dispatchBatch(Instant now, int limit) {
        Instant effectiveNow = Objects.requireNonNull(now, "now must not be null");
        if (limit < 1) {
            return 0;
        }
        List<MessageOutboxMessage> claimed = repository.claimRunnable(
                effectiveNow, effectiveNow.minus(sendingLease), limit
        );
        for (MessageOutboxMessage message : claimed) {
            dispatchClaimed(message, effectiveNow);
        }
        return claimed.size();
    }

    public boolean dispatchById(Long outboxId, Instant now) {
        Instant effectiveNow = Objects.requireNonNull(now, "now must not be null");
        Optional<MessageOutboxMessage> claimed = repository.claimById(
                Objects.requireNonNull(outboxId, "outboxId must not be null"),
                effectiveNow,
                effectiveNow.minus(sendingLease)
        );
        if (claimed.isEmpty()) {
            return false;
        }
        dispatchClaimed(claimed.get(), effectiveNow);
        return true;
    }

    private void dispatchClaimed(MessageOutboxMessage message, Instant now) {
        MessageOutboxMessage effectiveMessage = Objects.requireNonNull(message, "message must not be null");
        TraceContext.runWithTraceId(effectiveMessage.traceId(), () -> dispatchClaimedWithTrace(effectiveMessage, now));
    }

    private void dispatchClaimedWithTrace(MessageOutboxMessage effectiveMessage, Instant now) {
        try {
            var target = targets.restore(effectiveMessage.executionScope(),effectiveMessage.tenantId(),effectiveMessage.sourceAppId(),effectiveMessage.target());
            if (!target.channel().equals(effectiveMessage.toChannel())) throw new MessageException("Outbox target snapshot does not match its accepted revision");
            sender.send(target,effectiveMessage.toEnvelope());
        } catch (RuntimeException ex) {
            metrics.recordOutboxPublished(
                    effectiveMessage.channelCode(),
                    effectiveMessage.brokerType(),
                    "failure"
            );
            String outcome = transitionBrokerFailure(effectiveMessage, now, ex);
            log.warn(
                    "messageOutboxDispatched outboxId={} messageId={} channelCode={} brokerType={} outcome={} "
                            + "attempts={} maxAttempts={} errorType={} traceId={}",
                    effectiveMessage.outboxId(),
                    effectiveMessage.messageId(),
                    effectiveMessage.channelCode(),
                    effectiveMessage.brokerType(),
                    outcome,
                    effectiveMessage.attempts() + 1,
                    effectiveMessage.maxAttempts(),
                    ex.getClass().getName(),
                    effectiveMessage.traceId()
            );
            return;
        }

        try {
            boolean markedSent = repository.markSent(effectiveMessage.outboxId(), effectiveMessage.versionNo(), now);
            if (!markedSent) {
                throw new MessageException("failed to persist sent state for outbox message " + effectiveMessage.outboxId());
            }
            metrics.recordOutboxPublished(effectiveMessage.channelCode(), effectiveMessage.brokerType(), "success");
            log.info(
                    "messageOutboxDispatched outboxId={} messageId={} channelCode={} brokerType={} outcome=success "
                            + "attempts={} maxAttempts={} traceId={}",
                    effectiveMessage.outboxId(),
                    effectiveMessage.messageId(),
                    effectiveMessage.channelCode(),
                    effectiveMessage.brokerType(),
                    effectiveMessage.attempts() + 1,
                    effectiveMessage.maxAttempts(),
                    effectiveMessage.traceId()
            );
        } catch (MessageException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new MessageException(
                    "failed to persist sent state for outbox message " + effectiveMessage.outboxId(), ex
            );
        }
    }

    private String transitionBrokerFailure(MessageOutboxMessage message, Instant now, RuntimeException failure) {
        String error = MessageErrorSummary.from(failure);
        if (message.attempts() + 1 < message.maxAttempts()) {
            repository.markRetry(message.outboxId(), message.versionNo(), error, now.plus(retryDelay));
            return "retry";
        }
        repository.markFailed(message.outboxId(), message.versionNo(), error);
        return "failed";
    }

    private static Duration requirePositive(Duration value, String name) {
        Duration duration = Objects.requireNonNull(value, name + " must not be null");
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return duration;
    }
}
