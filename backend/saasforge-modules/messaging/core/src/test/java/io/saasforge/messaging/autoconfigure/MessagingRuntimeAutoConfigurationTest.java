package io.saasforge.messaging.autoconfigure;

import io.saasforge.messaging.adapter.runtime.MessagingClientRegistry;
import io.saasforge.messaging.adapter.runtime.MessagingSubscriptionCoordinator;
import io.saasforge.messaging.adapter.runtime.SpringMessageConsumerRegistrar;
import io.saasforge.messaging.adapter.persistence.mybatis.consume.MessageConsumeLogMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.outbox.MessageOutboxMapper;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageChannel;
import io.saasforge.messaging.core.MessageConsumerDispatcher;
import io.saasforge.messaging.core.MessageDestination;
import io.saasforge.messaging.core.MessageMetrics;
import io.saasforge.messaging.core.MessageOutboxDispatcher;
import io.saasforge.messaging.core.MessageOutboxMessage;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.MessagingTestTargets;
import io.saasforge.messaging.port.MessageConsumeLogRepository;
import io.saasforge.messaging.port.MessageOutboxRepository;
import io.saasforge.messaging.port.MessagePublisher;
import io.saasforge.messaging.port.MessageTargetSender;
import io.saasforge.messaging.port.config.MessagingConnectionAccessResolver;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.scheduledtask.adapter.scheduler.spring.SpringNodeFixedDelayTask;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessagingRuntimeAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
            MessagingPropertiesAutoConfiguration.class, MessagingRuntimeAutoConfiguration.class));
    private ApplicationContextRunner ports() {
        var transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return runner.withPropertyValues("saasforge.messaging.enabled=true")
                .withBean(MessagingTargetResolver.class, () -> mock(MessagingTargetResolver.class))
                .withBean(MessageTargetSender.class, () -> mock(MessageTargetSender.class))
                .withBean(PlatformTransactionManager.class, () -> transactionManager);
    }
    @Test void defaultsDoNotRequireBrokerInfrastructure() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(MessagingProperties.class);
            assertThat(context).doesNotHaveBean(MessagePublisher.class).doesNotHaveBean(MessageConsumerDispatcher.class);
        });
    }
    @Test void disabledDispatchDoesNotCreateClientsOrStaticConsumerRegistrars() {
        runner.withPropertyValues("saasforge.messaging.consumer.enabled=true", "saasforge.messaging.outbox.enabled=true")
                .withBean(MessageOutboxRepository.class, () -> mock(MessageOutboxRepository.class)).run(context ->
                        assertThat(context).hasNotFailed().doesNotHaveBean(MessagePublisher.class)
                                .doesNotHaveBean(SpringMessageConsumerRegistrar.class).doesNotHaveBean(SpringNodeFixedDelayTask.class));
    }
    @Test void enabledRuntimeRequiresItsDurableTargetPorts() {
        runner.withPropertyValues("saasforge.messaging.enabled=true").run(context -> assertThat(context).hasFailed());
    }
    @Test void registersDispatchersWithPersistenceAndTargetPorts() {
        ports().withBean(MessageOutboxRepository.class, () -> mock(MessageOutboxRepository.class))
                .withBean(MessageConsumeLogRepository.class, () -> mock(MessageConsumeLogRepository.class)).run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(MessagePublisher.class).hasSingleBean(MessageOutboxDispatcher.class).hasSingleBean(MessageConsumerDispatcher.class);
                    assertThat(context).doesNotHaveBean(MessageMetrics.class).doesNotHaveBean(SpringMessageConsumerRegistrar.class);
                });
    }
    @Test void metricsRemainOptionalAndUseTheApplicationRegistry() {
        ports().withBean(MeterRegistry.class, SimpleMeterRegistry::new).run(context -> assertThat(context).hasNotFailed().hasSingleBean(MessageMetrics.class));
    }
    @Test void registersRuntimeAfterMybatisRepositoriesAndKeepsRetentionContributors() {
        ports().withConfiguration(AutoConfigurations.of(MessagingPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean(MessageOutboxMapper.class, () -> mock(MessageOutboxMapper.class))
                .withBean(MessageConsumeLogMapper.class, () -> mock(MessageConsumeLogMapper.class)).run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(MessageOutboxRepository.class).hasSingleBean(MessageConsumeLogRepository.class)
                            .hasSingleBean(MessagePublisher.class).hasSingleBean(MessageConsumerDispatcher.class);
                    assertThat(context.getBeansOfType(RetentionCleanupContributor.class)).hasSize(8);
                });
    }
    @Test void durableAdmissionRequiresOneTransactionManager() {
        runner.withPropertyValues("saasforge.messaging.enabled=true")
                .withBean(MessagingTargetResolver.class, () -> mock(MessagingTargetResolver.class))
                .withBean(MessageTargetSender.class, () -> mock(MessageTargetSender.class))
                .withBean(MessageOutboxRepository.class, () -> mock(MessageOutboxRepository.class))
                .run(context -> assertThat(context).hasFailed());
    }
    @Test void configuredOutboxAttemptBudgetReachesTheAcceptedRecord() {
        var outbox = mock(MessageOutboxRepository.class); when(outbox.insert(any())).thenReturn(1L);
        ports().withBean(MessageOutboxRepository.class, () -> outbox).withPropertyValues("saasforge.messaging.outbox.max-attempts=9")
                .run(context -> {
                    var targets = context.getBean(MessagingTargetResolver.class);
                    var channel = new MessageChannel("async-job", MessageBrokerType.KAFKA, MessagePublishMode.RELIABLE_OUTBOX, new MessageDestination(Map.of("topic", "jobs")));
                    when(targets.resolve(any(), any())).thenReturn(MessagingTestTargets.target(channel, io.saasforge.security.ExecutionScope.APP, 11L));
                    context.getBean(MessagePublisher.class).publish(new MessagePublishCommand(io.saasforge.security.ExecutionScope.APP,
                            "async-job", "key", 2L, 11L, "trace", Map.of(), "{}"));
                    var accepted = ArgumentCaptor.forClass(MessageOutboxMessage.class); verify(outbox).insert(accepted.capture());
                    assertThat(accepted.getValue().maxAttempts()).isEqualTo(9);
                });
    }
    @Test void usesUnifiedNodeSchedulingForConfiguredOutboxBudgetAndCancelsOnShutdown() {
        var scheduler = mock(TaskScheduler.class); var future = mock(ScheduledFuture.class); var outbox = mock(MessageOutboxRepository.class);
        doReturn(future).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMillis(200)));
        ports().withBean(MessageOutboxRepository.class, () -> outbox).withBean(TaskScheduler.class, () -> scheduler)
                .withBean(Clock.class, () -> Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
                .withPropertyValues("saasforge.messaging.outbox.enabled=true", "saasforge.messaging.outbox.scan-interval=200ms", "saasforge.messaging.outbox.batch-size=23")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean("messageOutboxScheduler")).isInstanceOf(SpringNodeFixedDelayTask.class);
                    assertThat(context).hasSingleBean(io.saasforge.messaging.port.MessageOutboxWakeup.class);
                    var work = ArgumentCaptor.forClass(Runnable.class);
                    verify(scheduler).scheduleWithFixedDelay(work.capture(), eq(Duration.ofMillis(200))); work.getValue().run();
                    verify(outbox).claimRunnable(Instant.EPOCH, Instant.EPOCH.minus(Duration.ofMinutes(5)), 23);
                });
        verify(future).cancel(false);
    }
    @Test void clientRegistryIsLazyWithoutAnyConfiguredBrokerOrSubscription() {
        runner.withPropertyValues("saasforge.messaging.enabled=true")
                .withBean(MessagingConnectionAccessResolver.class, () -> mock(MessagingConnectionAccessResolver.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(MessagingClientRegistry.class));
    }

    @Test void lifecycleThreadsUseTheApplicationClassLoaderInsteadOfTheSubmittersOrSystemLoader() {
        var applicationLoader = new ClassLoader(getClass().getClassLoader()) { };
        var untrustedLoader = new ClassLoader(null) { };
        subscriptions(applicationLoader).run(context -> {
            assertThat(context).hasNotFailed();
            var executor = context.getBean("messagingLifecycleExecutor", ExecutorService.class);
            var submitter = Thread.currentThread();
            var originalLoader = submitter.getContextClassLoader();
            try {
                submitter.setContextClassLoader(untrustedLoader);
                assertThat(executor.submit(() -> Thread.currentThread().getContextClassLoader()).get(2, TimeUnit.SECONDS))
                        .isSameAs(applicationLoader);
            } finally { submitter.setContextClassLoader(originalLoader); }
        });
    }

    @Test void lifecycleThreadsRemainVirtualAndDoNotInheritRequestSecurityThreadLocals() {
        var untrustedSecurity = new InheritableThreadLocal<String>();
        subscriptions(getClass().getClassLoader()).run(context -> {
            assertThat(context).hasNotFailed();
            var executor = context.getBean("messagingLifecycleExecutor", ExecutorService.class);
            untrustedSecurity.set("untrusted-request-security-context");
            try {
                assertThat(executor.submit(() -> {
                    assertThat(Thread.currentThread().isVirtual()).isTrue();
                    return untrustedSecurity.get();
                }).get(2, TimeUnit.SECONDS)).isNull();
            } finally { untrustedSecurity.remove(); }
        });
    }

    private ApplicationContextRunner subscriptions(ClassLoader applicationLoader) {
        var scheduler = mock(TaskScheduler.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler).scheduleWithFixedDelay(any(Runnable.class), any(Duration.class));
        return new ApplicationContextRunner().withClassLoader(applicationLoader)
                .withConfiguration(AutoConfigurations.of(MessagingSubscriptionAutoConfiguration.class))
                .withPropertyValues("saasforge.messaging.enabled=true", "saasforge.messaging.consumer.enabled=true")
                .withBean(MessagingSubscriptionCoordinator.class, () -> mock(MessagingSubscriptionCoordinator.class))
                .withBean(TaskScheduler.class, () -> scheduler);
    }
}
