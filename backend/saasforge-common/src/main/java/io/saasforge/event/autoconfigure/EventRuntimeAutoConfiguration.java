package io.saasforge.event.autoconfigure;

import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.action.ActionDefinitionProvider;
import io.saasforge.event.action.ActionTriggerListener;
import io.saasforge.event.action.ActionTriggerPublisher;
import io.saasforge.event.action.DefaultActionCatalog;
import io.saasforge.event.action.DefaultActionTriggerPublisher;
import io.saasforge.event.catalog.DefaultEventCatalog;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.metrics.EventMetrics;
import io.saasforge.event.metrics.MicrometerEventMetrics;
import io.saasforge.event.port.AsyncEventDispatcher;
import io.saasforge.event.port.EventDispatchFailureHandler;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.event.publisher.DefaultEventPublisher;
import io.saasforge.event.publisher.EventPublisher;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

@AutoConfiguration(afterName = "io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration")
public class EventRuntimeAutoConfiguration {

    private static final Logger LOGGER = Logger.getLogger(EventRuntimeAutoConfiguration.class.getName());

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock eventClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(EventCatalog.class)
    public EventCatalog eventCatalog(List<EventDefinitionProvider> providers) {
        return new DefaultEventCatalog(providers);
    }

    @Bean
    @ConditionalOnMissingBean(ActionCatalog.class)
    public ActionCatalog actionCatalog(List<ActionDefinitionProvider> providers) {
        return new DefaultActionCatalog(providers);
    }

    @Bean
    @ConditionalOnMissingBean(ActionTriggerPublisher.class)
    public ActionTriggerPublisher actionTriggerPublisher(
            ActionCatalog catalog,
            List<ActionTriggerListener> listeners,
            Clock clock,
            ObjectProvider<EventMetrics> eventMetrics
    ) {
        return new DefaultActionTriggerPublisher(
                catalog,
                listeners,
                () -> UUID.randomUUID().toString(),
                clock,
                eventMetrics.getIfAvailable(EventMetrics::noop)
        );
    }

    @Bean
    @ConditionalOnBean(MeterRegistry.class)
    @ConditionalOnMissingBean(EventMetrics.class)
    public EventMetrics eventMetrics(MeterRegistry meterRegistry) {
        return new MicrometerEventMetrics(meterRegistry);
    }

    @Bean
    @ConditionalOnMissingBean(EventPublisher.class)
    public EventPublisher eventPublisher(
            List<DomainEventListener> listeners,
            ObjectProvider<AsyncEventDispatcher> asyncEventDispatcher,
            ObjectProvider<OutboxEventPublisher> outboxEventPublisher,
            ObjectProvider<EventDispatchFailureHandler> failureHandler,
            Clock clock,
            ObjectProvider<EventMetrics> eventMetrics
    ) {
        return new DefaultEventPublisher(
                listeners,
                asyncEventDispatcher.getIfAvailable(EventRuntimeAutoConfiguration::unavailableAsyncDispatcher),
                outboxEventPublisher.getIfAvailable(EventRuntimeAutoConfiguration::unavailableOutboxPublisher),
                () -> UUID.randomUUID().toString(),
                clock,
                failureHandler.getIfAvailable(EventRuntimeAutoConfiguration::logDispatchFailure),
                eventMetrics.getIfAvailable(EventMetrics::noop)
        );
    }

    private static AsyncEventDispatcher unavailableAsyncDispatcher() {
        return (listenerName, envelope) -> {
            throw new IllegalStateException("async event dispatcher is unavailable");
        };
    }

    private static OutboxEventPublisher unavailableOutboxPublisher() {
        return (listenerName, envelope) -> {
            throw new IllegalStateException("outbox event publisher is unavailable");
        };
    }

    private static EventDispatchFailureHandler logDispatchFailure() {
        return (listenerName, dispatchMode, envelope, exception) -> LOGGER.log(
                Level.WARNING,
                () -> "domain event dispatch failed: listener=" + listenerName
                        + ", mode=" + dispatchMode
                        + ", eventType=" + envelope.eventType()
                        + ", cause=" + exception.getClass().getSimpleName()
        );
    }
}
