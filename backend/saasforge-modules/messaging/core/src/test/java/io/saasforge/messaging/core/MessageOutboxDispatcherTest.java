package io.saasforge.messaging.core;

import io.saasforge.messaging.port.BrokerMessageSender;
import io.saasforge.messaging.port.MessageOutboxRepository;
import io.saasforge.security.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class MessageOutboxDispatcherTest {

    private final Instant now = Instant.parse("2026-07-23T00:00:00Z");
    private final Duration sendingLease = Duration.ofMinutes(5);
    private final RecordingRepository repository = new RecordingRepository();
    private final RecordingSender sender = new RecordingSender();
    private final RecordingMessageMetrics metrics = new RecordingMessageMetrics();
    private MessageOutboxDispatcher dispatcher;
    private final MessagingTargetResolver targets=org.mockito.Mockito.mock(MessagingTargetResolver.class);

    @AfterEach
    void clearTrace() {
        TraceContext.clear();
    }

    @BeforeEach
    void setUp() {
        dispatcher = new MessageOutboxDispatcher(repository, targets, MessagingTestTargets.sender(List.of(sender)), Duration.ofSeconds(30), sendingLease, metrics);
    }

    @Test
    void dispatcherClaimsBeforeSendingAndMarksSent(CapturedOutput output) {
        MessageOutboxMessage claimed = claimedMessage("msg-1", 0, 7);
        repository.claimBatch = List.of(claimed);

        int dispatched = dispatcher.dispatchBatch(now, 10);

        assertThat(dispatched).isEqualTo(1);
        assertThat(repository.claimRunnableCalls).isEqualTo(1);
        assertThat(repository.lastStaleBefore).isEqualTo(now.minus(sendingLease));
        assertThat(sender.sentMessageIds).containsExactly("msg-1");
        assertThat(sender.sentTraceIds).containsExactly("trace-1");
        assertThat(repository.sentIds).containsExactly(9001L);
        assertThat(repository.sentVersions).containsExactly(4L);
        assertThat(metrics.outbox).containsExactly("domain-event:ROCKETMQ:success");
        assertThat(output.getOut())
                .contains("messageOutboxDispatched outboxId=9001 messageId=msg-1 channelCode=domain-event brokerType=ROCKETMQ outcome=success")
                .contains("traceId=trace-1")
                .doesNotContain("{\"ok\":true}");
    }

    @Test
    void dispatchByIdClaimsSpecificRowBeforeSending() {
        repository.claimByIdResult = Optional.of(claimedMessage("msg-1", 0, 7));

        boolean dispatched = dispatcher.dispatchById(9001L, now);

        assertThat(dispatched).isTrue();
        assertThat(repository.claimedByIds).containsExactly(9001L);
        assertThat(sender.sentMessageIds).containsExactly("msg-1");
        assertThat(repository.sentIds).containsExactly(9001L);
    }

    @Test
    void dispatchByIdReturnsFalseWhenClaimMisses() {
        repository.claimByIdResult = Optional.empty();

        boolean dispatched = dispatcher.dispatchById(9001L, now);

        assertThat(dispatched).isFalse();
        assertThat(sender.sentMessageIds).isEmpty();
        assertThat(repository.sentIds).isEmpty();
    }

    @Test
    void dispatcherDoesNotRetryWhenMarkSentThrowsAfterBrokerSend() {
        repository.claimBatch = List.of(claimedMessage("msg-1", 2, 7));
        repository.markSentFailure = new IllegalStateException("database unavailable");

        assertThatThrownBy(() -> dispatcher.dispatchBatch(now, 10))
                .isInstanceOf(MessageException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        assertThat(repository.retryIds).isEmpty();
        assertThat(repository.failedIds).isEmpty();
    }

    @Test
    void dispatcherDoesNotRetryWhenMarkSentReturnsFalseAfterBrokerSend() {
        repository.claimBatch = List.of(claimedMessage("msg-1", 2, 7));
        repository.markSentResult = false;

        assertThatThrownBy(() -> dispatcher.dispatchBatch(now, 10))
                .isInstanceOf(MessageException.class);
        assertThat(repository.retryIds).isEmpty();
        assertThat(repository.failedIds).isEmpty();
    }

    @Test
    void dispatcherMarksRetryWhenAttemptsRemain() {
        sender.failure = new IllegalStateException("broker down: api-key=secret-value");
        repository.claimBatch = List.of(claimedMessage("msg-1", 2, 7));

        int dispatched = dispatcher.dispatchBatch(now, 10);

        assertThat(dispatched).isEqualTo(1);
        assertThat(repository.retryIds).containsExactly(9001L);
        assertThat(repository.retryErrors).containsExactly("IllegalStateException");
        assertThat(repository.retryErrors).noneMatch(error -> error.contains("api-key"));
        assertThat(metrics.outbox).containsExactly("domain-event:ROCKETMQ:failure");
    }

    @Test
    void dispatcherMarksFailedWhenAttemptsAreExhausted() {
        sender.failure = new IllegalStateException("broker down");
        repository.claimBatch = List.of(claimedMessage("msg-1", 6, 7));

        dispatcher.dispatchBatch(now, 10);

        assertThat(repository.failedIds).containsExactly(9001L);
    }

    @Test
    void dispatcherMarksRetryWhenSenderIsMissing() {
        repository.claimBatch = List.of(claimedMessage("msg-1", MessageBrokerType.KAFKA, 0, 7));

        int dispatched = dispatcher.dispatchBatch(now, 10);

        assertThat(dispatched).isEqualTo(1);
        assertThat(repository.retryIds).containsExactly(9001L);
        assertThat(repository.failedIds).isEmpty();
        assertThat(repository.sentIds).isEmpty();
        assertThat(metrics.outbox).containsExactly("domain-event:KAFKA:failure");
    }

    @Test
    void dispatcherSkipsRepositoryWhenLimitIsNotPositive() {
        int dispatched = dispatcher.dispatchBatch(now, 0);

        assertThat(dispatched).isZero();
        assertThat(repository.claimRunnableCalls).isZero();
    }

    private MessageOutboxMessage claimedMessage(String messageId, int attempts, int maxAttempts) {
        return claimedMessage(messageId, MessageBrokerType.ROCKETMQ, attempts, maxAttempts);
    }

    private MessageOutboxMessage claimedMessage(
            String messageId, MessageBrokerType brokerType, int attempts, int maxAttempts
    ) {
        MessageEnvelope envelope = new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                messageId,
                "domain-event",
                "key-1",
                brokerType,
                2L,
                1L,
                "trace-1",
                Map.of("eventType", "created"),
                "{\"ok\":true}",
                now,
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,1L));
        MessageOutboxMessage pending = MessageOutboxMessage.pending(
                envelope, new MessageDestination(Map.of("topic", "saasforge-domain-event")), now, maxAttempts
        );
        org.mockito.Mockito.when(targets.restore(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(MessagingTestTargets.target(pending.toChannel(),pending.executionScope(),pending.sourceAppId()));
        return new MessageOutboxMessage(io.saasforge.security.ExecutionScope.APP,
                9001L,
                pending.tenantId(),
                pending.sourceAppId(),
                pending.messageId(),
                pending.messageKey(),
                pending.channelCode(),
                pending.brokerType(),
                pending.destinationPayload(),
                pending.headersPayload(),
                pending.payload(),
                MessageOutboxStatus.SENDING,
                attempts,
                pending.maxAttempts(),
                pending.nextRunAt(),
                pending.sentAt(),
                pending.lastError(),
                pending.traceId(),
                4L,
                pending.createdAt(),
                now,
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,pending.sourceAppId()));
    }

    private static final class RecordingSender implements BrokerMessageSender {
        private RuntimeException failure;
        private final List<String> sentMessageIds = new ArrayList<>();
        private final List<String> sentTraceIds = new ArrayList<>();

        @Override
        public MessageBrokerType brokerType() {
            return MessageBrokerType.ROCKETMQ;
        }

        @Override
        public void send(MessageEnvelope envelope, MessageChannel channel) {
            sentTraceIds.add(TraceContext.currentTraceId());
            if (failure != null) {
                throw failure;
            }
            sentMessageIds.add(envelope.messageId());
        }
    }

    private static final class RecordingRepository implements MessageOutboxRepository {
        private List<MessageOutboxMessage> claimBatch = List.of();
        private Optional<MessageOutboxMessage> claimByIdResult = Optional.empty();
        private int claimRunnableCalls;
        private Instant lastStaleBefore;
        private final List<Long> claimedByIds = new ArrayList<>();
        private final List<Long> sentIds = new ArrayList<>();
        private final List<Long> sentVersions = new ArrayList<>();
        private final List<Long> retryIds = new ArrayList<>();
        private final List<String> retryErrors = new ArrayList<>();
        private final List<Long> failedIds = new ArrayList<>();
        private RuntimeException markSentFailure;
        private boolean markSentResult = true;

        @Override
        public Long insert(MessageOutboxMessage message) {
            return 1L;
        }

        @Override
        public List<MessageOutboxMessage> claimRunnable(Instant now, Instant staleBefore, int limit) {
            claimRunnableCalls++;
            lastStaleBefore = staleBefore;
            return claimBatch;
        }

        @Override
        public Optional<MessageOutboxMessage> claimById(Long outboxId, Instant now, Instant staleBefore) {
            claimedByIds.add(outboxId);
            return claimByIdResult;
        }

        @Override
        public boolean markSent(Long outboxId, long expectedVersionNo, Instant sentAt) {
            sentIds.add(outboxId);
            sentVersions.add(expectedVersionNo);
            if (markSentFailure != null) {
                throw markSentFailure;
            }
            return markSentResult;
        }

        @Override
        public boolean markRetry(Long outboxId, long expectedVersionNo, String lastError, Instant nextRunAt) {
            retryIds.add(outboxId);
            retryErrors.add(lastError);
            return true;
        }

        @Override
        public boolean markFailed(Long outboxId, long expectedVersionNo, String lastError) {
            failedIds.add(outboxId);
            return true;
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
