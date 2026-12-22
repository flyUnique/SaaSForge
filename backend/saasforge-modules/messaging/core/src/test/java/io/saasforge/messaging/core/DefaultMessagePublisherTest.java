package io.saasforge.messaging.core;

import io.saasforge.messaging.port.BrokerMessageSender;
import io.saasforge.messaging.port.MessageIdGenerator;
import io.saasforge.messaging.port.MessageOutboxRepository;
import io.saasforge.messaging.port.MessageOutboxWakeup;
import io.saasforge.messaging.port.MessagePublishFailureHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class DefaultMessagePublisherTest {

    private static final Instant NOW = Instant.parse("2026-07-23T00:00:00Z");
    private final RecordingOutbox outbox = new RecordingOutbox();
    private final RecordingWakeup wakeup = new RecordingWakeup();

    @Test
    void directPublishSendsThroughSelectedBrokerWithoutOutbox(CapturedOutput output) {
        RecordingSender sender = new RecordingSender(MessageBrokerType.KAFKA);
        RecordingMessageMetrics metrics = new RecordingMessageMetrics();
        DefaultMessagePublisher publisher = publisher(
                Map.of("async-job", channel("async-job", MessageBrokerType.KAFKA, MessagePublishMode.DIRECT)),
                List.of(sender),
                metrics
        );

        MessageEnvelope envelope = publisher.publish(command("async-job"));

        assertThat(sender.sent).containsExactly(envelope);
        assertThat(outbox.inserted).isEmpty();
        assertThat(metrics.outbox).containsExactly("async-job:KAFKA:success");
        assertThat(output.getOut())
                .contains("messagePublished messageId=msg-1 channelCode=async-job brokerType=KAFKA publishMode=DIRECT outcome=success")
                .contains("traceId=trace-1")
                .doesNotContain("{\"ok\":true}");
    }

    @Test
    void directPublishWithActiveTransactionSendsAfterCommit() {
        RecordingSender sender = new RecordingSender(MessageBrokerType.KAFKA);
        DefaultMessagePublisher publisher = publisher(
                Map.of("async-job", channel("async-job", MessageBrokerType.KAFKA, MessagePublishMode.DIRECT)),
                List.of(sender)
        );

        TransactionSynchronizationManager.initSynchronization();
        try {
            MessageEnvelope envelope = publisher.publish(command("async-job"));

            assertThat(sender.sent).isEmpty();
            TransactionSynchronizationUtils.triggerAfterCommit();
            assertThat(sender.sent).containsExactly(envelope);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void directPublishWithActiveTransactionCapturesFailureWithoutThrowingAfterCommit() {
        RecordingSender sender = new RecordingSender(MessageBrokerType.KAFKA);
        sender.failure = new IllegalStateException("broker down");
        RecordingFailureHandler failureHandler = new RecordingFailureHandler();
        DefaultMessagePublisher publisher = publisher(
                Map.of("async-job", channel("async-job", MessageBrokerType.KAFKA, MessagePublishMode.DIRECT)),
                List.of(sender),
                failureHandler
        );

        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publish(command("async-job"));

            assertThatCode(TransactionSynchronizationUtils::triggerAfterCommit).doesNotThrowAnyException();
            assertThat(failureHandler.exceptions).containsExactly(sender.failure);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void publishAfterCommitWithDirectModeSendsImmediatelyWithoutRegisteringAfterCommitAgain() {
        RecordingSender sender = new RecordingSender(MessageBrokerType.KAFKA);
        DefaultMessagePublisher publisher = publisher(
                Map.of("async-job", channel("async-job", MessageBrokerType.KAFKA, MessagePublishMode.DIRECT)),
                List.of(sender)
        );

        TransactionSynchronizationManager.initSynchronization();
        try {
            MessageEnvelope envelope = publisher.publishAfterCommit(command("async-job"));

            assertThat(sender.sent).containsExactly(envelope);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void directPublishWithActiveTransactionDoesNotSendAfterRollback() {
        RecordingSender sender = new RecordingSender(MessageBrokerType.KAFKA);
        DefaultMessagePublisher publisher = publisher(
                Map.of("async-job", channel("async-job", MessageBrokerType.KAFKA, MessagePublishMode.DIRECT)),
                List.of(sender)
        );

        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publish(command("async-job"));

            assertThat(sender.sent).isEmpty();
            TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            assertThat(sender.sent).isEmpty();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void reliableOutboxPublishStoresMessageWithoutCallingBrokerAndWakesImmediatelyOutsideTransaction(
            CapturedOutput output
    ) {
        RecordingSender sender = new RecordingSender(MessageBrokerType.ROCKETMQ);
        RecordingMessageMetrics metrics = new RecordingMessageMetrics();
        DefaultMessagePublisher publisher = publisher(
                Map.of("domain-event", channel("domain-event", MessageBrokerType.ROCKETMQ, MessagePublishMode.RELIABLE_OUTBOX)),
                List.of(sender),
                metrics
        );

        MessageEnvelope envelope = publisher.publish(command("domain-event"));

        assertThat(sender.sent).isEmpty();
        assertThat(outbox.inserted).extracting(MessageOutboxMessage::messageId).containsExactly(envelope.messageId());
        assertThat(wakeup.wokenOutboxIds).containsExactly(9001L);
        assertThat(metrics.outbox).containsExactly("domain-event:ROCKETMQ:success");
        assertThat(output.getOut())
                .contains("messageEnqueued outboxId=9001 messageId=msg-1 channelCode=domain-event brokerType=ROCKETMQ publishMode=RELIABLE_OUTBOX")
                .contains("traceId=trace-1")
                .doesNotContain("{\"ok\":true}");
    }

    @Test
    void reliableOutboxPublishWakesAfterCommitWhenTransactionIsActive() {
        RecordingSender sender = new RecordingSender(MessageBrokerType.ROCKETMQ);
        DefaultMessagePublisher publisher = publisher(
                Map.of("domain-event", channel("domain-event", MessageBrokerType.ROCKETMQ, MessagePublishMode.RELIABLE_OUTBOX)),
                List.of(sender)
        );

        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publish(command("domain-event"));

            assertThat(wakeup.wokenOutboxIds).isEmpty();
            TransactionSynchronizationUtils.triggerAfterCommit();
            assertThat(wakeup.wokenOutboxIds).containsExactly(9001L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void publishAfterCommitWithReliableOutboxUsesCommittedTransactionAndWakes() {
        RecordingTransactionOperations transactionOperations = new RecordingTransactionOperations();
        DefaultMessagePublisher publisher = publisher(
                Map.of("domain-event", channel("domain-event", MessageBrokerType.ROCKETMQ, MessagePublishMode.RELIABLE_OUTBOX)),
                List.of(new RecordingSender(MessageBrokerType.ROCKETMQ)),
                MessagePublishFailureHandler.noOp(),
                transactionOperations
        );

        MessageEnvelope envelope = publisher.publishAfterCommit(command("domain-event"));

        assertThat(transactionOperations.executions).isEqualTo(1);
        assertThat(outbox.inserted).extracting(MessageOutboxMessage::messageId).containsExactly(envelope.messageId());
        assertThat(wakeup.wokenOutboxIds).containsExactly(9001L);
    }

    @Test
    void missingSenderFailsFast() {
        DefaultMessagePublisher publisher = publisher(
                Map.of("domain-event", channel("domain-event", MessageBrokerType.RABBITMQ, MessagePublishMode.DIRECT)),
                List.of()
        );

        assertThatThrownBy(() -> publisher.publish(command("domain-event")))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("RABBITMQ");
    }

    @Test
    void directPublishFailureNotifiesFailureHandlerAndThrowsMessageException() {
        RecordingSender sender = new RecordingSender(MessageBrokerType.KAFKA);
        sender.failure = new IllegalStateException("broker down");
        RecordingFailureHandler failureHandler = new RecordingFailureHandler();
        RecordingMessageMetrics metrics = new RecordingMessageMetrics();
        DefaultMessagePublisher publisher = publisher(
                Map.of("async-job", channel("async-job", MessageBrokerType.KAFKA, MessagePublishMode.DIRECT)),
                List.of(sender),
                failureHandler,
                metrics
        );

        assertThatThrownBy(() -> publisher.publish(command("async-job")))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("KAFKA")
                .hasCause(sender.failure);
        assertThat(failureHandler.channels).extracting(MessageChannel::brokerType).containsExactly(MessageBrokerType.KAFKA);
        assertThat(failureHandler.exceptions).containsExactly(sender.failure);
        assertThat(metrics.outbox).containsExactly("async-job:KAFKA:failure");
    }

    @Test
    void directPublishPreservesBrokerFailureWhenFailureHandlerThrows() {
        RecordingSender sender = new RecordingSender(MessageBrokerType.KAFKA);
        sender.failure = new IllegalStateException("broker down");
        DefaultMessagePublisher publisher = publisher(
                Map.of("async-job", channel("async-job", MessageBrokerType.KAFKA, MessagePublishMode.DIRECT)),
                List.of(sender),
                (channel, envelope, exception) -> {
                    throw new IllegalArgumentException("failure handler down");
                }
        );

        assertThatThrownBy(() -> publisher.publish(command("async-job")))
                .isInstanceOf(MessageException.class)
                .hasCause(sender.failure);
    }

    private DefaultMessagePublisher publisher(Map<String, MessageChannel> channels, List<BrokerMessageSender> senders) {
        return publisher(channels, senders, MessagePublishFailureHandler.noOp());
    }

    private DefaultMessagePublisher publisher(
            Map<String, MessageChannel> channels,
            List<BrokerMessageSender> senders,
            MessageMetrics metrics
    ) {
        return publisher(channels, senders, MessagePublishFailureHandler.noOp(), metrics);
    }

    private DefaultMessagePublisher publisher(
            Map<String, MessageChannel> channels,
            List<BrokerMessageSender> senders,
            MessagePublishFailureHandler failureHandler
    ) {
        MessageIdGenerator idGenerator = () -> "msg-1";
        return new DefaultMessagePublisher(io.saasforge.messaging.core.MessagingTestTargets.resolver(channels),
                io.saasforge.messaging.core.MessagingTestTargets.sender(senders),
                outbox,
                idGenerator,
                Clock.fixed(NOW, ZoneOffset.UTC),
                failureHandler,
                10,
                org.springframework.transaction.support.TransactionOperations.withoutTransaction(),
                () -> wakeup,
                MessageMetrics.noop());
    }

    private DefaultMessagePublisher publisher(
            Map<String, MessageChannel> channels,
            List<BrokerMessageSender> senders,
            MessagePublishFailureHandler failureHandler,
            MessageMetrics metrics
    ) {
        MessageIdGenerator idGenerator = () -> "msg-1";
        return new DefaultMessagePublisher(io.saasforge.messaging.core.MessagingTestTargets.resolver(channels),
                io.saasforge.messaging.core.MessagingTestTargets.sender(senders),
                outbox,
                idGenerator,
                Clock.fixed(NOW, ZoneOffset.UTC),
                failureHandler,
                10,
                org.springframework.transaction.support.TransactionOperations.withoutTransaction(),
                () -> wakeup,
                metrics);
    }

    private DefaultMessagePublisher publisher(
            Map<String, MessageChannel> channels,
            List<BrokerMessageSender> senders,
            MessagePublishFailureHandler failureHandler,
            TransactionOperations transactionOperations
    ) {
        MessageIdGenerator idGenerator = () -> "msg-1";
        return new DefaultMessagePublisher(io.saasforge.messaging.core.MessagingTestTargets.resolver(channels),
                io.saasforge.messaging.core.MessagingTestTargets.sender(senders),
                outbox,
                idGenerator,
                Clock.fixed(NOW, ZoneOffset.UTC),
                failureHandler,
                10,
                transactionOperations,
                () -> wakeup,
                MessageMetrics.noop());
    }

    private static MessagePublishCommand command(String channelCode) {
        return new MessagePublishCommand(io.saasforge.security.ExecutionScope.APP,
                channelCode,
                "key-1",
                2L,
                1L,
                "trace-1",
                Map.of("eventType", "created"),
                "{\"ok\":true}");
    }

    private static MessageChannel channel(String code, MessageBrokerType brokerType, MessagePublishMode publishMode) {
        return new MessageChannel(code, brokerType, publishMode, new MessageDestination(Map.of("topic", "saasforge-test")));
    }

    private static final class RecordingSender implements BrokerMessageSender {
        private final MessageBrokerType brokerType;
        private final List<MessageEnvelope> sent = new ArrayList<>();
        private RuntimeException failure;

        private RecordingSender(MessageBrokerType brokerType) {
            this.brokerType = brokerType;
        }

        @Override
        public MessageBrokerType brokerType() {
            return brokerType;
        }

        @Override
        public void send(MessageEnvelope envelope, MessageChannel channel) {
            if (failure != null) {
                throw failure;
            }
            sent.add(envelope);
        }
    }

    private static final class RecordingFailureHandler implements MessagePublishFailureHandler {
        private final List<MessageChannel> channels = new ArrayList<>();
        private final List<RuntimeException> exceptions = new ArrayList<>();

        @Override
        public void handle(MessageChannel channel, MessageEnvelope envelope, RuntimeException exception) {
            channels.add(channel);
            exceptions.add(exception);
        }
    }

    private static final class RecordingTransactionOperations implements TransactionOperations {
        private int executions;

        @Override
        public <T> T execute(TransactionCallback<T> action) {
            executions++;
            return action.doInTransaction(new SimpleTransactionStatus());
        }
    }

    private static final class RecordingWakeup implements MessageOutboxWakeup {
        private final List<Long> wokenOutboxIds = new ArrayList<>();

        @Override
        public void wake(Long outboxId) {
            wokenOutboxIds.add(outboxId);
        }
    }

    private static final class RecordingOutbox implements MessageOutboxRepository {
        private final List<MessageOutboxMessage> inserted = new ArrayList<>();

        @Override
        public Long insert(MessageOutboxMessage message) {
            inserted.add(message);
            return 9001L;
        }

        @Override
        public List<MessageOutboxMessage> claimRunnable(Instant now, Instant staleBefore, int limit) {
            return List.of();
        }

        @Override
        public Optional<MessageOutboxMessage> claimById(Long outboxId, Instant now, Instant staleBefore) {
            return Optional.empty();
        }

        @Override
        public boolean markSent(Long outboxId, long expectedVersionNo, Instant sentAt) {
            return false;
        }

        @Override
        public boolean markRetry(Long outboxId, long expectedVersionNo, String lastError, Instant nextRunAt) {
            return false;
        }

        @Override
        public boolean markFailed(Long outboxId, long expectedVersionNo, String lastError) {
            return false;
        }
    }

    private static final class RecordingMessageMetrics implements MessageMetrics {
        private final List<String> outbox = new ArrayList<>();

        @Override
        public void recordOutboxPublished(String channelCode, MessageBrokerType broker, String outcome) {
            outbox.add(channelCode + ":" + broker + ":" + outcome);
        }

        @Override
        public void recordConsumer(String channelCode, MessageBrokerType broker, String outcome, Duration duration) {
        }
    }
}
