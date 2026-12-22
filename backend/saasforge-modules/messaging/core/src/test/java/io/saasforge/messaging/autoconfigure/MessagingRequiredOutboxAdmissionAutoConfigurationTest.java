package io.saasforge.messaging.autoconfigure;

import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.messaging.core.MessageOutboxDispatcher;
import io.saasforge.messaging.core.MessageOutboxMessage;
import io.saasforge.messaging.port.MessageOutboxRepository;
import io.saasforge.messaging.port.MessagePublisher;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;

class MessagingRequiredOutboxAdmissionAutoConfigurationTest {
    private io.saasforge.messaging.core.MessagePublishMode mode=io.saasforge.messaging.core.MessagePublishMode.RELIABLE_OUTBOX;
    private final MessageOutboxRepository rows = mock(MessageOutboxRepository.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessagingPropertiesAutoConfiguration.class,
                    MessagingRequiredOutboxAdmissionAutoConfiguration.class))
            .withBean(MessageOutboxRepository.class, () -> rows)
            .withBean(io.saasforge.messaging.core.MessagingTargetResolver.class,() -> io.saasforge.messaging.core.MessagingTestTargets.resolver(Map.of("domain-event",new io.saasforge.messaging.core.MessageChannel("domain-event",io.saasforge.messaging.core.MessageBrokerType.KAFKA,mode,new io.saasforge.messaging.core.MessageDestination(Map.of("topic","events"))))))
            .withBean(org.springframework.transaction.PlatformTransactionManager.class,Transactions::new)
            .withBean(ObjectMapper.class, () -> JsonMapper.builder().findAndAddModules().build())
            .withPropertyValues("saasforge.messaging.enabled=false", "saasforge.messaging.channels.domain-event.broker=kafka",
                    "saasforge.messaging.channels.domain-event.kafka.topic=domain-events");

    @Test
    void disabledBrokerStillAdmitsRequiredIntentWithoutPublisherOrDispatcherAndKeepsOrdinaryEnqueueDisabled() {
        org.mockito.Mockito.when(rows.insert(any())).thenReturn(1L);
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(OutboxEventPublisher.class)
                    .doesNotHaveBean(MessagePublisher.class).doesNotHaveBean(MessageOutboxDispatcher.class);
            var bridge = context.getBean(OutboxEventPublisher.class);
            assertThatThrownBy(() -> bridge.enqueue("listener", event())).isInstanceOf(UnsupportedOperationException.class);
            new TransactionTemplate(new Transactions()).executeWithoutResult(status -> bridge.enqueueRequired("listener", event()));
            var captured = org.mockito.ArgumentCaptor.forClass(MessageOutboxMessage.class);
            verify(rows).insert(captured.capture());
            assertThat(captured.getValue().tenantId()).isEqualTo(2L);
            assertThat(captured.getValue().sourceAppId()).isEqualTo(10L);
            assertThat(captured.getValue().payload()).contains("event-1", "listener");
        });
    }
    @Test
    void directChannelAndMissingTransactionFailClosedWithoutAnInsert() {
        mode=io.saasforge.messaging.core.MessagePublishMode.DIRECT;
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(OutboxEventPublisher.class);
            assertThatThrownBy(() -> new TransactionTemplate(new Transactions()).executeWithoutResult(status ->
                    context.getBean(OutboxEventPublisher.class).enqueueRequired("listener", event())))
                    .hasMessageContaining("RELIABLE_OUTBOX");
            verify(rows, never()).insert(any());
        });
        runner.run(context -> assertThatThrownBy(() -> context.getBean(OutboxEventPublisher.class).enqueueRequired("listener", event()))
                .hasMessageContaining("requires a transaction"));
    }
    private static EventEnvelope event() {
        return new EventEnvelope("event-1", "test.ready", 1, "test", "3", Instant.now(), Map.of("requestId", "3"),
                Map.of("executionScope", "APP", "tenantId", "2", "sourceAppId", "10", "traceId", "trace-1"));
    }
    private static final class Transactions extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) { }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    }
}
