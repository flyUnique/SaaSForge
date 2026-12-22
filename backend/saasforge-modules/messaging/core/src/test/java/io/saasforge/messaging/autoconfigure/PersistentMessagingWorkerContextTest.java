package io.saasforge.messaging.autoconfigure;

import io.saasforge.messaging.adapter.runtime.MessagingSubscriptionCoordinator;
import io.saasforge.messaging.core.MessageConsumerDispatcher;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.port.config.MessagingConnectionAccessResolver;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import io.saasforge.messaging.port.config.MessagingSubscriptionObservationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;
import java.time.Clock;
import java.util.concurrent.ScheduledFuture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

class PersistentMessagingWorkerContextTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessagingSubscriptionAutoConfiguration.class));
    @Test void producerRoleCreatesNoCoordinatorEvenWhenPortsArePresent() {
        ports().withPropertyValues("saasforge.messaging.enabled=true").run(context ->
                assertThat(context).hasNotFailed().doesNotHaveBean(MessagingSubscriptionCoordinator.class));
    }
    @Test void consumerRoleRequiresRealInfrastructureIdentity() {
        ports().withPropertyValues("saasforge.messaging.enabled=true", "saasforge.messaging.consumer.enabled=true")
                .run(context -> assertThat(context).hasFailed());
    }
    @Test void consumerRoleSchedulesPersistentSubscriptionsWithExplicitNodeIdentity() {
        ports().withPropertyValues("saasforge.messaging.enabled=true", "saasforge.messaging.consumer.enabled=true")
                .withBean(MessagingNodeIdentity.class, () -> new MessagingNodeIdentity(1L, "node-a", "boot-a", "workers"))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(MessagingSubscriptionCoordinator.class));
    }
    @Test void consumerUsesTheSuppliedSharedLifecycleExecutorWithoutOwningItsLifetime() {
        java.util.concurrent.Executor supplied=Runnable::run;
        ports().withPropertyValues("saasforge.messaging.enabled=true","saasforge.messaging.consumer.enabled=true")
                .withBean("messagingLifecycleExecutor",java.util.concurrent.Executor.class,() -> supplied)
                .withBean(MessagingNodeIdentity.class,() -> new MessagingNodeIdentity(1L,"node-a","boot-a","workers"))
                .run(context -> assertThat(context).hasNotFailed().getBean("messagingLifecycleExecutor").isSameAs(supplied));
    }
    private ApplicationContextRunner ports() {
        var scheduler = mock(TaskScheduler.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), any(java.time.Duration.class));
        return runner.withBean(TaskScheduler.class, () -> scheduler).withBean(Clock.class, Clock::systemUTC)
                .withBean(MessageConsumerDispatcher.class, () -> mock(MessageConsumerDispatcher.class))
                .withBean(MessagingSubscriptionCatalog.class, () -> mock(MessagingSubscriptionCatalog.class))
                .withBean(MessagingConnectionAccessResolver.class, () -> mock(MessagingConnectionAccessResolver.class))
                .withBean(MessagingSubscriptionObservationRepository.class, () -> mock(MessagingSubscriptionObservationRepository.class));
    }
}
