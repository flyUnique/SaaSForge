package io.saasforge.app.fileparsing.notification;

import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.fileparsing.adapter.delivery.FileParseCompletionEventDefinitions;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionEvent;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.notification.application.CreateNotificationFromTriggerCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationTriggerResult;
import io.saasforge.notification.autoconfigure.NotificationMessagingAutoConfiguration;
import io.saasforge.notification.port.NotificationEventAsyncOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;

class FileParseCompletionNotificationConfigurationTest {
    @Test
    void ownsOnlyThreeV1FactsAndDurablyRoutesBeforeNotificationCreationWithoutSyncDuplicate() {
        var service = mock(NotificationApplicationService.class);
        when(service.createFromTrigger(any())).thenReturn(NotificationTriggerResult.noMatch());
        var queued = new ArrayList<EventEnvelope>();
        var listenerNames = new ArrayList<String>();
        new ApplicationContextRunner().withUserConfiguration(FileParseCompletionNotificationConfiguration.class)
                .withConfiguration(AutoConfigurations.of(EventRuntimeAutoConfiguration.class, NotificationMessagingAutoConfiguration.class))
                .withBean(NotificationApplicationService.class, () -> service)
                .withBean(AppContextResolver.class, () -> id -> new AppContext(id, "app-" + id, "App " + id, 1))
                .withBean(EventDefinitionProvider.class, FileParseCompletionEventDefinitions::new)
                .withBean(OutboxEventPublisher.class, () -> new OutboxEventPublisher() {
                    public void enqueue(String listener, EventEnvelope envelope) { listenerNames.add(listener); queued.add(envelope); }
                    public void enqueueRequired(String listener, EventEnvelope envelope) { enqueue(listener, envelope); }
                })
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(NotificationEventAsyncOwner.class).owns("file-parsing.candidate-ready", 1)).isTrue();
                    assertThat(context.getBean(NotificationEventAsyncOwner.class).owns("file-parsing.adopted", 1)).isTrue();
                    assertThat(context.getBean(NotificationEventAsyncOwner.class).owns("file-parsing.parsing-failed", 1)).isTrue();
                    assertThat(context.getBean(NotificationEventAsyncOwner.class).owns("file-parsing.candidate-ready", 2)).isFalse();
                    assertThat(context.getBean(NotificationEventAsyncOwner.class).owns("test.normal", 1)).isFalse();
                    var fact = new FileParseCompletionFact(new FileParseExecutionScope(1L, 10L, 3L),
                            FileParseCompletionFact.Kind.CANDIDATE_READY, 4L, 5L, null, "a".repeat(64), "CANDIDATE_READY",
                            Instant.parse("2026-10-23T12:00:00Z"), "async-job:7", "trace-1");
                    new TransactionTemplate(new TestTransactions()).executeWithoutResult(status -> context.getBean(EventPublisher.class)
                            .publishRequired(new FileParseCompletionEvent(fact), new StandardEventContext(1L,
                                    new AppContext(10L, "app-10", "App 10", 1), "trace-1").toEventContext()));
                    assertThat(queued).hasSize(1);
                    verifyNoInteractions(service);
                    DomainEventListener consumer = context.getBeansOfType(DomainEventListener.class).values().stream()
                            .filter(listener -> listenerNames.getFirst().equals(listener.listenerName())).findFirst().orElseThrow();
                    consumer.onEvent(queued.getFirst());
                    var command = org.mockito.ArgumentCaptor.forClass(CreateNotificationFromTriggerCommand.class);
                    verify(service).createFromTrigger(command.capture());
                    assertThat(command.getValue().triggerId()).isEqualTo(queued.getFirst().eventId());
                    assertThat(command.getValue().context().appId()).isEqualTo(10L);
                    assertThat(command.getValue().context().tenantId()).isEqualTo(1L);
                    assertThat(command.getValue().variables()).doesNotContainKeys("endpoint", "credential", "candidate");
                    when(service.createFromTrigger(any())).thenThrow(new IllegalStateException("transient database outage"));
                    assertThatThrownBy(() -> consumer.onEvent(queued.getFirst())).hasMessage("transient database outage");
                });
    }
    private static final class TestTransactions extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {}
        @Override protected void doCommit(DefaultTransactionStatus status) {}
        @Override protected void doRollback(DefaultTransactionStatus status) {}
    }
}
