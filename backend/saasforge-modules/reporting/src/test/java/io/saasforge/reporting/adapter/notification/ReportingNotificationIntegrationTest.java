package io.saasforge.reporting.adapter.notification;

import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.publisher.DefaultEventPublisher;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportingNotificationEvent;
import io.saasforge.reporting.domain.event.ReportingEventDefinitionProvider;
import io.saasforge.security.TraceContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReportingNotificationIntegrationTest {

    @Test
    void reportingEventsExposeOnlyLowSensitiveFields() {
        ReportingEventDefinitionProvider provider = new ReportingEventDefinitionProvider();

        EventDefinition definition = provider.definitions().stream()
                .filter(candidate -> candidate.eventType().equals("report.execution.succeeded"))
                .findFirst()
                .orElseThrow();

        assertThat(provider.definitions()).extracting(EventDefinition::eventType).containsExactly(
                "report.execution.succeeded",
                "report.execution.failed",
                "report.export.succeeded",
                "report.export.failed",
                "report.share.created",
                "report.schedule.disabled"
        );
        assertThat(definition.fields().keySet())
                .contains("reportDefinitionId", "reportCode", "executionId", "snapshotId", "traceId")
                .doesNotContain("parameters", "rows", "fileCode", "fileUrl", "sql", "token");
        assertThat(provider.definitions()).allSatisfy(candidate -> {
            assertThat(candidate.schemaVersion()).isEqualTo(1);
            assertThat(candidate.sourceModule()).isEqualTo("reporting");
            assertThat(candidate.notificationTriggerable()).isTrue();
        });
    }

    @Test
    void eventPublisherAdapterUsesNormalRuntimeSoAfterCommitListenersWaitForCommit() {
        RecordingAfterCommitListener listener = new RecordingAfterCommitListener();
        DefaultEventPublisher publisher = new DefaultEventPublisher(
                List.of(listener),
                (listenerName, envelope) -> { },
                (listenerName, envelope) -> { },
                () -> "event-1",
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
        );
        ReportNotificationPort notificationPort = new EventPublisherReportNotificationAdapter(publisher);
        ReportingNotificationEvent event = new ReportingNotificationEvent(
                "report.export.succeeded",
                "report_export",
                "701",
                Map.of("exportId", 701L, "traceId", "trace-runtime")
        );

        TransactionSynchronizationManager.initSynchronization();
        try {
            TraceContext.setTraceId("22222222222222222222222222222222");

            notificationPort.publish(EventContext.of("traceId", "trace-runtime"), event);

            assertThat(listener.received).isEmpty();

            TransactionSynchronizationUtils.triggerAfterCommit();

            assertThat(listener.received).hasSize(1);
            assertThat(listener.received.getFirst().eventType()).isEqualTo("report.export.succeeded");
        } finally {
            TraceContext.clear();
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void eventPublisherAdapterPublishesOnlyTheNotificationEventPayload() {
        RecordingEventPublisher publisher = new RecordingEventPublisher();
        ReportNotificationPort notificationPort = new EventPublisherReportNotificationAdapter(publisher);
        ReportingNotificationEvent event = new ReportingNotificationEvent(
                "report.export.succeeded",
                "report_export",
                "701",
                Map.of("reportDefinitionId", 101L, "exportId", 701L, "traceId", "trace-1")
        );

        notificationPort.publish(EventContext.of("traceId", "trace-1"), event);

        assertThat(publisher.events).hasSize(1);
        assertThat(publisher.events.getFirst().eventType()).isEqualTo("report.export.succeeded");
        assertThat(publisher.events.getFirst().payload()).containsOnlyKeys("reportDefinitionId", "exportId", "traceId");
    }

    @Test
    void reportingRecipientResolversRegisterTheExpectedStrategyCodes() {
        List<MessageRecipientStrategyResolverPort> resolvers = List.of(
                new ReportScheduleRecipientsStrategyResolver(),
                new ReportExecutionRequesterRecipientStrategyResolver(),
                new ReportShareCreatorRecipientStrategyResolver()
        );

        assertThat(resolvers).extracting(resolver -> resolver.definition().strategyType()).containsExactly(
                "REPORT_SCHEDULE_RECIPIENTS",
                "REPORT_EXECUTION_REQUESTER",
                "REPORT_SHARE_CREATOR"
        );
    }

    private static final class RecordingEventPublisher implements EventPublisher {
        private final List<io.saasforge.event.model.DomainEvent> events = new ArrayList<>();

        @Override
        public EventEnvelope publish(io.saasforge.event.model.DomainEvent event, EventContext context) {
            events.add(event);
            return new EventEnvelope("event-1", event.eventType(), event.schemaVersion(), event.aggregateType(),
                    event.aggregateId(), java.time.Instant.EPOCH, event.payload(), context.values());
        }
    }

    private static final class RecordingAfterCommitListener implements DomainEventListener {
        private final List<EventEnvelope> received = new ArrayList<>();

        @Override
        public String listenerName() {
            return "recording-report-notification-listener";
        }

        @Override
        public String eventType() {
            return "report.export.succeeded";
        }

        @Override
        public EventDispatchMode dispatchMode() {
            return EventDispatchMode.SYNC_AFTER_COMMIT;
        }

        @Override
        public void onEvent(EventEnvelope envelope) {
            received.add(envelope);
        }
    }
}
