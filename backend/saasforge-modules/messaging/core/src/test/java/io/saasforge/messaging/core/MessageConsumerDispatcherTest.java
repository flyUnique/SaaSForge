package io.saasforge.messaging.core;

import io.saasforge.messaging.port.MessageConsumeLogRepository;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.security.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class MessageConsumerDispatcherTest {

    private static final Instant NOW = Instant.parse("2026-07-23T00:00:00Z");
    private final RecordingConsumeLog consumeLog = new RecordingConsumeLog();
    private final RecordingHandler handler = new RecordingHandler();
    private final RecordingMessageMetrics metrics = new RecordingMessageMetrics();
    private MessageConsumerDispatcher dispatcher;

    @AfterEach
    void clearTrace() {
        TraceContext.clear();
    }

    @BeforeEach
    void setUp() {
        dispatcher = dispatcher(consumerCode -> true);
    }

    @Test
    void alreadySucceededMessageIsAckedWithoutCallingHandler() {
        consumeLog.startResult = MessageConsumeStartResult.alreadySucceeded(2L);

        dispatcher.dispatch(envelope("msg-1"),io.saasforge.messaging.core.MessagingTestTargets.source(envelope("msg-1"),"domain-event"));

        assertThat(handler.received).isEmpty();
        assertThat(metrics.consumers).containsExactly("domain-event:ROCKETMQ:skipped");
    }

    @Test
    void alreadyProcessingMessageIsRethrownWithoutCallingHandler() {
        consumeLog.startResult = MessageConsumeStartResult.alreadyProcessing(2L);

        assertThatThrownBy(() -> dispatcher.dispatch(envelope("msg-1"),io.saasforge.messaging.core.MessagingTestTargets.source(envelope("msg-1"),"domain-event")))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("already processing");

        assertThat(handler.received).isEmpty();
        assertThat(consumeLog.succeededMessages).isEmpty();
        assertThat(consumeLog.failedMessages).isEmpty();
        assertThat(metrics.consumers).containsExactly("domain-event:ROCKETMQ:failure");
    }

    @Test
    void disabledConsumerIsRethrownWithoutStartingConsumeLog() {
        dispatcher = dispatcher(consumerCode -> false);

        assertThatThrownBy(() -> dispatcher.dispatch(envelope("msg-1"),io.saasforge.messaging.core.MessagingTestTargets.source(envelope("msg-1"),"domain-event")))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("disabled");

        assertThat(consumeLog.tryStartMessages).isEmpty();
        assertThat(handler.received).isEmpty();
        assertThat(metrics.consumers).containsExactly("domain-event:ROCKETMQ:failure");
    }

    @Test
    void handlerFailureMarksFailedAndRethrows() {
        handler.failure = new IllegalStateException("listener failed: bank-account=123456789");

        assertThatThrownBy(() -> dispatcher.dispatch(envelope("msg-1"),io.saasforge.messaging.core.MessagingTestTargets.source(envelope("msg-1"),"domain-event")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("listener failed");
        assertThat(consumeLog.failedMessages).containsExactly("msg-1");
        assertThat(consumeLog.failedErrors).containsExactly("IllegalStateException");
        assertThat(consumeLog.failedErrors).noneMatch(error -> error.contains("bank-account"));
        assertThat(metrics.consumers).containsExactly("domain-event:ROCKETMQ:failure");
    }

    @Test
    void handlerSuccessMarksMessageSucceeded(CapturedOutput output) {
        dispatcher.dispatch(envelope("msg-1"),io.saasforge.messaging.core.MessagingTestTargets.source(envelope("msg-1"),"domain-event"));

        assertThat(handler.received).extracting(MessageEnvelope::messageId).containsExactly("msg-1");
        assertThat(handler.receivedTraceIds).containsExactly("trace-1");
        assertThat(consumeLog.succeededMessages).containsExactly("msg-1");
        assertThat(consumeLog.succeededClaimVersions).containsExactly(0L);
        assertThat(metrics.consumers).containsExactly("domain-event:ROCKETMQ:success");
        assertThat(output.getOut())
                .contains("messageConsumed messageId=msg-1 channelCode=domain-event brokerType=ROCKETMQ consumerCode=domain-event outcome=success")
                .contains("traceId=trace-1")
                .doesNotContain("{}");
    }

    @Test
    void resolvesHandlersWhenDispatching() {
        List<MessageHandler> handlers = new ArrayList<>();
        dispatcher = new MessageConsumerDispatcher(consumeLog,
                io.saasforge.messaging.core.MessagingTestTargets.consumerResolver(),
                () -> List.copyOf(handlers),
                Clock.fixed(NOW, ZoneOffset.UTC),
                consumerCode -> true,
                metrics);
        handlers.add(handler);

        dispatcher.dispatch(envelope("msg-1"),io.saasforge.messaging.core.MessagingTestTargets.source(envelope("msg-1"),"domain-event"));

        assertThat(handler.received).extracting(MessageEnvelope::messageId).containsExactly("msg-1");
    }

    @Test
    void staleClaimCannotOverwriteNewerTerminalState() {
        consumeLog.beforeMarkSucceeded = () -> consumeLog.completeWithNewerClaim(MessageConsumeStatus.SUCCEEDED, 1L);

        assertThatThrownBy(() -> dispatcher.dispatch(envelope("msg-1"),io.saasforge.messaging.core.MessagingTestTargets.source(envelope("msg-1"),"domain-event")))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("claim");

        assertThat(consumeLog.status).isEqualTo(MessageConsumeStatus.SUCCEEDED);
        assertThat(consumeLog.versionNo).isEqualTo(1L);
        assertThat(consumeLog.succeededClaimVersions).containsExactly(0L);
        assertThat(consumeLog.failedMessages).isEmpty();
    }

    private static MessageEnvelope envelope(String messageId) {
        return new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                messageId,
                "domain-event",
                "key-1",
                MessageBrokerType.ROCKETMQ,
                2L,
                1L,
                "trace-1",
                Map.of(),
                "{}",
                NOW,
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,1L));
    }

    private MessageConsumerDispatcher dispatcher(Predicate<String> consumerEnabled) {
        return new MessageConsumerDispatcher(consumeLog,
                io.saasforge.messaging.core.MessagingTestTargets.consumerResolver(),
                () -> List.of(handler),
                Clock.fixed(NOW, ZoneOffset.UTC),
                consumerEnabled,
                metrics);
    }

    private static final class RecordingHandler implements MessageHandler {
        private final List<MessageEnvelope> received = new ArrayList<>();
        private final List<String> receivedTraceIds = new ArrayList<>();
        private RuntimeException failure;

        @Override
        public String consumerCode() {
            return "domain-event";
        }

        @Override
        public String channelCode() {
            return "domain-event";
        }

        @Override
        public void handle(MessageEnvelope envelope) {
            receivedTraceIds.add(TraceContext.currentTraceId());
            if (failure != null) {
                throw failure;
            }
            received.add(envelope);
        }
    }

    private static final class RecordingConsumeLog implements MessageConsumeLogRepository {
        private MessageConsumeStartResult startResult = MessageConsumeStartResult.started(0L);
        private final List<String> tryStartMessages = new ArrayList<>();
        private final List<String> succeededMessages = new ArrayList<>();
        private final List<Long> succeededClaimVersions = new ArrayList<>();
        private final List<String> failedMessages = new ArrayList<>();
        private final List<String> failedErrors = new ArrayList<>();
        private MessageConsumeStatus status = MessageConsumeStatus.PROCESSING;
        private long versionNo;
        private Runnable beforeMarkSucceeded = () -> { };

        @Override
        public MessageConsumeStartResult tryStart(MessageEnvelope envelope, io.saasforge.messaging.core.MessageReceiveContext source) {
            tryStartMessages.add(envelope.messageId());
            return startResult;
        }

        @Override
        public boolean markSucceeded(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long connectionId, String consumerCode, String messageId, long expectedVersionNo, Instant now) {
            beforeMarkSucceeded.run();
            succeededMessages.add(messageId);
            succeededClaimVersions.add(expectedVersionNo);
            if (status != MessageConsumeStatus.PROCESSING || versionNo != expectedVersionNo) {
                return false;
            }
            status = MessageConsumeStatus.SUCCEEDED;
            versionNo++;
            return true;
        }

        @Override
        public boolean markFailed(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long connectionId, String consumerCode, String messageId, long expectedVersionNo, String lastError, Instant now) {
            failedMessages.add(messageId);
            failedErrors.add(lastError);
            if (status != MessageConsumeStatus.PROCESSING || versionNo != expectedVersionNo) {
                return false;
            }
            status = MessageConsumeStatus.FAILED;
            versionNo++;
            return true;
        }

        private void completeWithNewerClaim(MessageConsumeStatus newStatus, long newVersionNo) {
            status = newStatus;
            versionNo = newVersionNo;
        }
    }

    private static final class RecordingMessageMetrics implements MessageMetrics {
        private final List<String> consumers = new ArrayList<>();

        @Override
        public void recordOutboxPublished(String channelCode, MessageBrokerType broker, String outcome) {
        }

        @Override
        public void recordConsumer(String channelCode, MessageBrokerType broker, String outcome, Duration duration) {
            consumers.add(channelCode + ":" + broker + ":" + outcome);
        }
    }
}
