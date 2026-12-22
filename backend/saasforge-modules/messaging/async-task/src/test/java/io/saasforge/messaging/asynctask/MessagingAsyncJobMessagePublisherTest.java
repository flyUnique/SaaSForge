package io.saasforge.messaging.asynctask;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.port.MessagePublisher;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MessagingAsyncJobMessagePublisherTest {

    private final RecordingMessagePublisher messagePublisher = new RecordingMessagePublisher();
    private final MessagingAsyncJobMessagePublisher publisher = new MessagingAsyncJobMessagePublisher(messagePublisher, new tools.jackson.databind.json.JsonMapper(), io.saasforge.messaging.asynctask.MessagingTaskTestTargets.bindings(), org.springframework.transaction.support.TransactionOperations.withoutTransaction());

    @Test
    void publishesJobIdOnlyToAsyncJobChannel() {
        publisher.publish(asyncJob(2L, 1L, 9001L, "trace-1"));

        assertThat(messagePublisher.commands).hasSize(1);
        assertThat(messagePublisher.afterCommitCommands).isEmpty();
        MessagePublishCommand command = messagePublisher.commands.getFirst();
        assertThat(command.channelCode()).isEqualTo("async-job");
        assertThat(command.messageKey()).isEqualTo("async-job:9001");
        assertThat(command.tenantId()).isEqualTo(2L);
        assertThat(command.sourceAppId()).isEqualTo(1L);
        assertThat(command.traceId()).isEqualTo("trace-1");
        assertThat(command.headers()).containsExactlyEntriesOf(Map.of("messageType", "async-job"));
        assertThat(command.payload()).isEqualTo("{\"jobId\":\"9001\"}");
    }

    @Test
    void publishesPlatformMqWithoutAnInventedApp() {
        AsyncJob job = AsyncJob.create(1L, null, 9021L, io.saasforge.asynctask.core.AsyncJobRequester.system(),
                "platform-job", "technical", "run-1", Map.of(), 1, null, AsyncJobTriggerMode.MQ, 0, null,
                "platform-trace", Instant.EPOCH, io.saasforge.security.ExecutionScope.PLATFORM);
        publisher.publish(job);
        assertThat(messagePublisher.commands).hasSize(1);
        MessagePublishCommand command = messagePublisher.commands.getFirst();
        assertThat(command.tenantId()).isEqualTo(1L);
        assertThat(command.sourceAppId()).isNull();
    }

    @Test
    void admitsIntentInsideAnActiveTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            publisher.publish(asyncJob(2L, 1L, 9001L, "trace-1"));
            assertThat(messagePublisher.commands).hasSize(1);
            assertThat(messagePublisher.afterCommitCommands).isEmpty();
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    private static AsyncJob asyncJob(Long tenantId, Long sourceAppId, Long jobId, String traceId) {
        return AsyncJob.create(
                tenantId,
                sourceAppId,
                jobId,
                "async_job",
                "order",
                "order-1",
                Map.of(),
                1,
                null,
                AsyncJobTriggerMode.MQ,
                0,
                null,
                traceId,
                Instant.EPOCH
        );
    }

    private static final class RecordingMessagePublisher implements MessagePublisher {
        private final List<MessagePublishCommand> commands = new ArrayList<>();
        private final List<MessagePublishCommand> afterCommitCommands = new ArrayList<>();

        @Override public io.saasforge.messaging.core.MessageEnvelope publishRequired(MessagePublishCommand command) {
            assertThat(command.targetSelector()).isInstanceOf(io.saasforge.messaging.core.MessageTargetSelector.AdmittedTarget.class);
            commands.add(command);return null;
        }
        @Override public io.saasforge.messaging.core.MessageEnvelope publish(MessagePublishCommand command) {
            throw new AssertionError("MQ tasks require durable publication");
        }

        @Override
        public io.saasforge.messaging.core.MessageEnvelope publishAfterCommit(MessagePublishCommand command) {
            throw new AssertionError("MQ tasks must not use best-effort post-commit publication");
        }
    }
}
