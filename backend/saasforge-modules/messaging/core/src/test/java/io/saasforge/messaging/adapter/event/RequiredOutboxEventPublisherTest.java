package io.saasforge.messaging.adapter.event;

import io.saasforge.event.model.EventEnvelope;
import io.saasforge.messaging.core.DefaultMessagePublisher;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageOutboxMessage;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.port.MessageOutboxRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class RequiredOutboxEventPublisherTest {
    @Test
    void directChannelRejectsRequiredIntentBeforeAnySenderOrOutboxWrite() {
        List<MessageOutboxMessage> rows = new ArrayList<>();
        var bridge = bridge(MessagePublishMode.DIRECT, rows, false);
        var transaction = new RecordingTransactionManager(rows);
        assertThatThrownBy(() -> new TransactionTemplate(transaction).executeWithoutResult(status ->
                bridge.enqueueRequired("completion", envelope())))
                .isInstanceOf(IllegalStateException.class).hasMessage("required message publication requires RELIABLE_OUTBOX");
        assertThat(rows).isEmpty();
        assertThat(transaction.rolledBack).isTrue();
    }

    @Test
    void reliableChannelPersistsSafeScopedIntentInCallerTransaction() {
        List<MessageOutboxMessage> rows = new ArrayList<>();
        var bridge = bridge(MessagePublishMode.RELIABLE_OUTBOX, rows, false);
        new TransactionTemplate(new RecordingTransactionManager(rows)).executeWithoutResult(status ->
                bridge.enqueueRequired("completion", envelope()));
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().sourceAppId()).isEqualTo(10L);
        assertThat(rows.getFirst().tenantId()).isEqualTo(2L);
        assertThat(rows.getFirst().payload()).contains("event-1", "completion");
    }

    @Test
    void requiredOutboxFailurePropagatesAndRollsBackCallerTransaction() {
        List<MessageOutboxMessage> rows = new ArrayList<>();
        var bridge = bridge(MessagePublishMode.RELIABLE_OUTBOX, rows, true);
        var transaction = new RecordingTransactionManager(rows);
        assertThatThrownBy(() -> new TransactionTemplate(transaction).executeWithoutResult(status ->
                bridge.enqueueRequired("completion", envelope())))
                .isInstanceOf(IllegalStateException.class).hasMessage("insert failed");
        assertThat(transaction.rolledBack).isTrue();
        assertThat(rows).isEmpty();
    }

    @Test
    void requiredEnqueueRejectsMissingCallerTransaction() {
        assertThatThrownBy(() -> bridge(MessagePublishMode.RELIABLE_OUTBOX, new ArrayList<>(), false)
                .enqueueRequired("completion", envelope()))
                .isInstanceOf(IllegalStateException.class).hasMessage("required message publication requires a transaction");
    }

    private static MessagingOutboxEventPublisher bridge(MessagePublishMode mode, List<MessageOutboxMessage> rows, boolean fail) {
        MessageOutboxRepository repository = mock(MessageOutboxRepository.class);
        doAnswer(call -> {
            rows.add(call.getArgument(0));
            if (fail) { throw new IllegalStateException("insert failed"); }
            return 1L;
        }).when(repository).insert(any());
        var publisher = new DefaultMessagePublisher(io.saasforge.messaging.core.MessagingTestTargets.resolver(Map.of("domain-event", new MessageChannel("domain-event",
                MessageBrokerType.RABBITMQ, mode, new MessageDestination(Map.of("exchange", "test"))))),
                io.saasforge.messaging.core.MessagingTestTargets.sender(List.of()),
                repository,
                () -> "message-1",
                Clock.systemUTC(),
                org.springframework.transaction.support.TransactionOperations.withoutTransaction());
        return new MessagingOutboxEventPublisher(publisher, JsonMapper.builder().findAndAddModules().build(), () -> null);
    }
    private static EventEnvelope envelope() {
        return new EventEnvelope("event-1", "file-parsing.candidate-ready", 1, "file-parse-request", "3",
                Instant.parse("2026-10-23T00:00:00Z"), Map.of("requestId", "3"), Map.of("executionScope", "APP",
                "tenantId", "2", "sourceAppId", "10", "traceId", "trace-1"));
    }

    /** Transactional persistence boundary fixture; full database rollback belongs to root app integration. */
    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {
        private final List<MessageOutboxMessage> rows;
        private boolean rolledBack;
        private int initialSize;
        private RecordingTransactionManager(List<MessageOutboxMessage> rows) { this.rows = rows; }
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) { initialSize = rows.size(); }
        @Override protected void doCommit(DefaultTransactionStatus status) {}
        @Override protected void doRollback(DefaultTransactionStatus status) {
            rolledBack = true;
            rows.subList(initialSize, rows.size()).clear();
        }
    }
}
