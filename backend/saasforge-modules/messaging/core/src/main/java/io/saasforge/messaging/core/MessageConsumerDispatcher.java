package io.saasforge.messaging.core;

import io.saasforge.messaging.port.MessageConsumeLogRepository;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.messaging.port.MessageReceiver;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

public final class MessageConsumerDispatcher implements MessageReceiver {

    private static final Logger log = LoggerFactory.getLogger(MessageConsumerDispatcher.class);

    private final MessageConsumeLogRepository consumeLogRepository;
    private final MessagingTargetResolver targets;
    private final Supplier<List<MessageHandler>> handlers;
    private final Clock clock;
    private final Predicate<String> consumerEnabled;
    private final MessageMetrics metrics;

    public MessageConsumerDispatcher(
            MessageConsumeLogRepository consumeLogRepository,
            MessagingTargetResolver targets,
            Supplier<List<MessageHandler>> handlers,
            Clock clock,
            Predicate<String> consumerEnabled
    ) {
        this(consumeLogRepository, targets, handlers, clock, consumerEnabled, MessageMetrics.noop());
    }

    public MessageConsumerDispatcher(
            MessageConsumeLogRepository consumeLogRepository,
            MessagingTargetResolver targets,
            Supplier<List<MessageHandler>> handlers,
            Clock clock,
            Predicate<String> consumerEnabled,
            MessageMetrics metrics
    ) {
        this.consumeLogRepository = Objects.requireNonNull(consumeLogRepository, "consumeLogRepository must not be null");
        this.targets = Objects.requireNonNull(targets,"target resolver required");
        this.handlers = Objects.requireNonNull(handlers, "handlers must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.consumerEnabled = Objects.requireNonNull(consumerEnabled, "consumerEnabled must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
    }

    @Override
    public void receive(MessageEnvelope envelope, MessageReceiveContext source) {
        dispatch(envelope, source);
    }

    public void dispatch(MessageEnvelope envelope, MessageReceiveContext source) {
        receive(envelope, source, () -> { }, () -> { });
    }

    @Override
    public void receive(MessageEnvelope envelope, MessageReceiveContext source, Runnable admit, Runnable verifyReplay) {
        MessageEnvelope effectiveEnvelope = Objects.requireNonNull(envelope, "envelope must not be null");
        Objects.requireNonNull(source,"actual receive context required");
        TraceContext.runWithTraceId(effectiveEnvelope.traceId(), () -> dispatchWithTrace(effectiveEnvelope, source, admit, verifyReplay));
    }

    private void dispatchWithTrace(MessageEnvelope effectiveEnvelope, MessageReceiveContext source, Runnable admit, Runnable verifyReplay) {
        String effectiveConsumerCode=source.consumerCode();
        Instant startedAt = clock.instant();
        if (!consumerEnabled.test(effectiveConsumerCode)) {
            recordConsumer(effectiveEnvelope, effectiveConsumerCode, "failure", startedAt);
            throw new MessageException("message consumer is disabled: " + effectiveConsumerCode);
        }
        if (!source.connectionId().equals(effectiveEnvelope.target().connectionId())
                || source.channel().brokerType()!=effectiveEnvelope.brokerType()
                || !source.channel().channelCode().equals(effectiveEnvelope.channelCode())) {
            throw new MessageException("message source does not match the actual Broker subscription");
        }
        if (source.subscriptionOwner().scope()==io.saasforge.metadata.MetadataScope.APP
                && !source.subscriptionOwner().appId().equals(effectiveEnvelope.sourceAppId())) {
            admit.run();
            recordConsumer(effectiveEnvelope,effectiveConsumerCode,"skipped",startedAt);
            return;
        }
        var accepted=targets.restore(effectiveEnvelope.executionScope(),effectiveEnvelope.tenantId(),effectiveEnvelope.sourceAppId(),effectiveEnvelope.target());
        if (!accepted.channel().destination().equals(source.channel().destination()) || accepted.channel().brokerType()!=source.channel().brokerType()
                || !accepted.channel().channelCode().equals(source.channel().channelCode())) {
            throw new MessageException("message target does not match the actual subscription destination");
        }
        if (consumeLogRepository.hasSucceeded(effectiveEnvelope, source)) {
            verifyReplay.run();
            recordConsumer(effectiveEnvelope,effectiveConsumerCode,"skipped",startedAt);
            return;
        }
        admit.run();
        MessageConsumeStartResult startResult = consumeLogRepository.tryStart(effectiveEnvelope, source);
        if (startResult.status() == MessageConsumeStartResult.Status.ALREADY_SUCCEEDED) {
            recordConsumer(effectiveEnvelope, effectiveConsumerCode, "skipped", startedAt);
            return;
        }
        if (startResult.status() == MessageConsumeStartResult.Status.ALREADY_PROCESSING) {
            recordConsumer(effectiveEnvelope, effectiveConsumerCode, "failure", startedAt);
            throw new MessageException("message is already processing for consumer " + effectiveConsumerCode);
        }
        try {
            MessageHandler handler = requireHandler(effectiveConsumerCode);
            if (!handler.channelCode().equals(effectiveEnvelope.channelCode())) {
                throw new MessageException("consumer " + effectiveConsumerCode + " does not handle channel " + effectiveEnvelope.channelCode());
            }
            handler.handle(effectiveEnvelope);
        } catch (RuntimeException ex) {
            boolean markedFailed = consumeLogRepository.markFailed(
                    effectiveEnvelope.executionScope(), effectiveEnvelope.tenantId(), effectiveEnvelope.sourceAppId(), source.connectionId(),
                    effectiveConsumerCode, effectiveEnvelope.messageId(), startResult.versionNo(),
                    MessageErrorSummary.from(ex), clock.instant()
            );
            if (!markedFailed) {
                recordConsumer(effectiveEnvelope, effectiveConsumerCode, "failure", startedAt);
                throw new MessageException("message consume failure claim is no longer active for consumer " + effectiveConsumerCode, ex);
            }
            recordConsumer(effectiveEnvelope, effectiveConsumerCode, "failure", startedAt);
            throw ex;
        }
        boolean markedSucceeded = consumeLogRepository.markSucceeded(
                effectiveEnvelope.executionScope(), effectiveEnvelope.tenantId(), effectiveEnvelope.sourceAppId(), source.connectionId(),
                effectiveConsumerCode, effectiveEnvelope.messageId(), startResult.versionNo(), clock.instant()
        );
        if (!markedSucceeded) {
            recordConsumer(effectiveEnvelope, effectiveConsumerCode, "failure", startedAt);
            throw new MessageException("message consume success claim is no longer active for consumer " + effectiveConsumerCode);
        }
        recordConsumer(effectiveEnvelope, effectiveConsumerCode, "success", startedAt);
    }

    private void recordConsumer(MessageEnvelope envelope, String consumerCode, String outcome, Instant startedAt) {
        Duration duration = Duration.between(startedAt, clock.instant());
        metrics.recordConsumer(
                envelope.channelCode(),
                envelope.brokerType(),
                outcome,
                duration
        );
        if ("failure".equals(outcome)) {
            log.warn(
                    "messageConsumed messageId={} channelCode={} brokerType={} consumerCode={} outcome={} "
                            + "durationMs={} traceId={}",
                    envelope.messageId(),
                    envelope.channelCode(),
                    envelope.brokerType(),
                    consumerCode,
                    outcome,
                    duration.toMillis(),
                    envelope.traceId()
            );
            return;
        }
        log.info(
                "messageConsumed messageId={} channelCode={} brokerType={} consumerCode={} outcome={} "
                        + "durationMs={} traceId={}",
                envelope.messageId(),
                envelope.channelCode(),
                envelope.brokerType(),
                consumerCode,
                outcome,
                duration.toMillis(),
                envelope.traceId()
        );
    }

    private MessageHandler requireHandler(String consumerCode) {
        MessageHandler handler = handlerMap(handlers.get()).get(consumerCode);
        if (handler == null) {
            throw new MessageException("message handler is not configured for consumer " + consumerCode);
        }
        return handler;
    }

    private static Map<String, MessageHandler> handlerMap(List<MessageHandler> handlers) {
        Map<String, MessageHandler> handlerMap = new LinkedHashMap<>();
        for (MessageHandler handler : Objects.requireNonNull(handlers, "handlers must not be null")) {
            MessageHandler effectiveHandler = Objects.requireNonNull(handler, "handler must not be null");
            if (handlerMap.putIfAbsent(effectiveHandler.consumerCode(), effectiveHandler) != null) {
                throw new IllegalArgumentException("multiple message handlers configured for consumer " + effectiveHandler.consumerCode());
            }
        }
        return Map.copyOf(handlerMap);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

}
