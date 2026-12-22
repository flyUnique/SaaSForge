package io.saasforge.event.autoconfigure;

import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.action.ActionDefinition;
import io.saasforge.event.action.ActionOutcome;
import io.saasforge.event.action.ActionTriggerPublisher;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.metrics.EventMetrics;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.publisher.EventPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class EventRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EventRuntimeAutoConfiguration.class));

    @Test
    void createsAnInProcessEventPublisherForRegisteredListeners() {
        RecordingListener listener = new RecordingListener();

        contextRunner.withBean(DomainEventListener.class, () -> listener)
                .run(context -> {
                    EventPublisher publisher = context.getBean(EventPublisher.class);

                    EventEnvelope envelope = publisher.publish(new SampleEvent(), EventContext.of("tenantId", "1"));

                    assertThat(listener.received).containsExactly(envelope);
                    assertThat(envelope.context()).containsEntry("tenantId", "1");
                });
    }

    @Test
    void createsAnEventCatalogForRegisteredDefinitionProviders() {
        EventDefinition workflowEvent = definition("workflow.node-submitted", "workflow");
        EventDefinition paymentEvent = definition("payment.succeeded", "payment");

        contextRunner
                .withBean(
                        "workflowEventDefinitionProvider",
                        EventDefinitionProvider.class,
                        () -> provider("workflow", "workflow-events", workflowEvent)
                )
                .withBean(
                        "paymentEventDefinitionProvider",
                        EventDefinitionProvider.class,
                        () -> provider("payment", "payment-events", paymentEvent)
                )
                .run(context -> assertThat(context.getBean(EventCatalog.class).notificationDefinitions())
                        .containsExactly(paymentEvent, workflowEvent));
    }

    @Test
    void createsActionRuntimeBeansWithoutProviders() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(ActionCatalog.class);
            assertThat(context).hasSingleBean(ActionTriggerPublisher.class);
            assertThat(context.getBean(ActionCatalog.class).notificationDefinitions()).isEmpty();
        });
    }

    @Test
    void createsEventMetricsWhenMeterRegistryExists() {
        contextRunner
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .run(context -> assertThat(context).hasSingleBean(EventMetrics.class));
    }

    @Test
    void doesNotCreateEventMetricsWithoutMeterRegistry() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(EventMetrics.class));
    }

    @Test
    void backsOffForCustomActionRuntimeBeans() {
        ActionCatalog customCatalog = new ActionCatalog() {
            @Override
            public Optional<ActionDefinition> find(
                    String actionCode,
                    ActionOutcome outcome,
                    int schemaVersion
            ) {
                return Optional.empty();
            }

            @Override
            public List<ActionDefinition> notificationDefinitions() {
                return List.of();
            }
        };
        ActionTriggerPublisher customPublisher = (actionCode, schemaVersion, bizType, bizId, payload, context) -> null;

        contextRunner
                .withBean(ActionCatalog.class, () -> customCatalog)
                .withBean(ActionTriggerPublisher.class, () -> customPublisher)
                .run(context -> {
                    assertThat(context).hasSingleBean(ActionCatalog.class);
                    assertThat(context).hasSingleBean(ActionTriggerPublisher.class);
                    assertThat(context.getBean(ActionCatalog.class)).isSameAs(customCatalog);
                    assertThat(context.getBean(ActionTriggerPublisher.class)).isSameAs(customPublisher);
                });
    }

    private static EventDefinitionProvider provider(
            String sourceModule,
            String providerId,
            EventDefinition... definitions
    ) {
        return new TestEventDefinitionProvider(sourceModule, providerId, List.of(definitions));
    }

    private static EventDefinition definition(String eventType, String sourceModule) {
        return new EventDefinition(
                eventType,
                "测试事件",
                "自动装配测试事件",
                sourceModule,
                sourceModule,
                1,
                true,
                Map.of()
        );
    }

    private static final class RecordingListener implements DomainEventListener {
        private final List<EventEnvelope> received = new ArrayList<>();

        @Override
        public String listenerName() {
            return "event-runtime-test";
        }

        @Override
        public String eventType() {
            return "event.runtime.test";
        }

        @Override
        public EventDispatchMode dispatchMode() {
            return EventDispatchMode.SYNC_IN_TX;
        }

        @Override
        public void onEvent(EventEnvelope envelope) {
            received.add(envelope);
        }
    }

    private record TestEventDefinitionProvider(
            String sourceModule,
            String providerId,
            List<EventDefinition> definitions
    ) implements EventDefinitionProvider {
    }

    private static final class SampleEvent implements DomainEvent {
        @Override
        public String eventType() {
            return "event.runtime.test";
        }

        @Override
        public String aggregateType() {
            return "test";
        }

        @Override
        public String aggregateId() {
            return "1";
        }

        @Override
        public Map<String, Object> payload() {
            return Map.of();
        }
    }
}
