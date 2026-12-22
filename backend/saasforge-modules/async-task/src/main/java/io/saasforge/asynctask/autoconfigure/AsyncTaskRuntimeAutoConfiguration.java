package io.saasforge.asynctask.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.adapter.security.CompactAsyncJobWritebackTokenClassifier;
import io.saasforge.asynctask.adapter.security.HmacAsyncJobWritebackTokenService;
import io.saasforge.asynctask.adapter.trigger.CompositeAsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.AsyncJobExecutionRouter;
import io.saasforge.asynctask.adapter.trigger.MqAsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.SpringTransactionAwareAsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.ThreadPoolAsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.DeferredThreadAsyncJobTrigger;
import io.saasforge.asynctask.adapter.trigger.AsyncJobThreadRescheduleHook;
import io.saasforge.asynctask.adapter.trigger.AsyncJobWakeupTimer;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobCancellationService;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobLocalExecutionService;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobResultWritebackService;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobWaitingCallbackPreparationService;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobMetrics;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.MicrometerAsyncJobMetrics;
import io.saasforge.asynctask.core.RepositoryAsyncJobCancellationProbe;
import io.saasforge.asynctask.core.ResumableStepExecutor;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparationRegistry;
import io.saasforge.asynctask.port.AsyncJobCancellationProbe;
import io.saasforge.asynctask.port.AsyncJobLocalExecutionUseCase;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import io.saasforge.asynctask.port.AsyncJobExecutionStartContributor;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobMessagePublisher;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobResultWritebackHandler;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationCoordinator;
import io.saasforge.asynctask.port.AsyncJobWaitingCallbackPreparationHook;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenClassifier;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.Optional;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.stream.Stream;

@AutoConfiguration(
        after = AsyncTaskPersistenceAutoConfiguration.class,
        afterName = "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration"
)
@ConditionalOnClass({AsyncJobService.class, AsyncJobRepository.class})
@ConditionalOnBean(AsyncJobRepository.class)
@EnableConfigurationProperties(AsyncTaskProperties.class)
public class AsyncTaskRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(AsyncJobWritebackTokenClassifier.class)
    public AsyncJobWritebackTokenClassifier asyncJobWritebackTokenClassifier(ObjectProvider<ObjectMapper> objectMapper) {
        return new CompactAsyncJobWritebackTokenClassifier(objectMapper.getIfAvailable(ObjectMapper::new));
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(AsyncHookDispatcher.class)
    public AsyncHookDispatcher asyncHookDispatcher(ObjectProvider<AsyncJobHook> hooks) {
        return new AsyncHookDispatcher(() -> hooks.orderedStream().toList());
    }

    @Bean
    @ConditionalOnBean(MeterRegistry.class)
    @ConditionalOnMissingBean(AsyncJobMetrics.class)
    public AsyncJobMetrics asyncJobMetrics(MeterRegistry meterRegistry) {
        return new MicrometerAsyncJobMetrics(meterRegistry);
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobResultTransitionService.class)
    public AsyncJobResultTransitionService asyncJobResultTransitionService(
            Clock clock,
            AsyncTaskProperties properties,
            AsyncHookDispatcher hookDispatcher
    ) {
        return new AsyncJobResultTransitionService(clock, properties.retryDelay(), hookDispatcher);
    }

    @Bean
    @ConditionalOnMissingBean(name = "asyncJobTriggerExecutor")
    public Executor asyncJobTriggerExecutor(AsyncTaskProperties properties) {
        AsyncTaskProperties.TriggerExecutor executorProperties = properties.triggerExecutor();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(executorProperties.coreSize());
        executor.setMaxPoolSize(executorProperties.maxSize());
        executor.setQueueCapacity(executorProperties.queueCapacity());
        executor.setThreadNamePrefix(executorProperties.threadNamePrefix());
        executor.initialize();
        return executor;
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobWorker.class)
    public AsyncJobWorker asyncJobWorker(
            AsyncJobRepository repository,
            ObjectProvider<AsyncJobHandler> handlers,
            Clock clock,
            AsyncJobResultTransitionService transitionService,
            AsyncHookDispatcher hookDispatcher,
            ObjectProvider<AsyncJobMetrics> metrics,
            ObjectProvider<AsyncJobWaitingCallbackPreparationCoordinator> waitingCallbackPreparationCoordinator,
            ObjectProvider<AsyncJobExecutionStartContributor> executionStartContributors
    ) {
        return new AsyncJobWorker(
                repository,
                () -> handlers.orderedStream().toList(),
                clock,
                transitionService,
                hookDispatcher,
                metrics.getIfAvailable(AsyncJobMetrics::noop),
                Optional.ofNullable(waitingCallbackPreparationCoordinator.getIfAvailable()),
                () -> executionStartContributors.orderedStream().toList()
        );
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobExecutionRouter.class)
    public AsyncJobExecutionRouter asyncJobExecutionRouter(
            @Qualifier("asyncJobTriggerExecutor") Executor executor,
            ObjectProvider<AsyncJobExecutionLane> lanes
    ) {
        return new AsyncJobExecutionRouter(executor, () -> lanes.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean(ThreadPoolAsyncJobTrigger.class)
    public ThreadPoolAsyncJobTrigger threadPoolAsyncJobTrigger(
            AsyncJobWorker worker,
            AsyncJobExecutionRouter executionRouter
    ) {
        return new ThreadPoolAsyncJobTrigger(worker, executionRouter);
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobWakeupTimer.class)
    public AsyncJobWakeupTimer asyncJobWakeupTimer(org.springframework.context.ApplicationContext context) {
        return AsyncJobWakeupTimer.managed(context.getClassLoader());
    }

    @Bean
    @ConditionalOnMissingBean(DeferredThreadAsyncJobTrigger.class)
    public DeferredThreadAsyncJobTrigger deferredThreadAsyncJobTrigger(ThreadPoolAsyncJobTrigger immediate,
            AsyncJobWakeupTimer timer, Clock clock, AsyncTaskProperties properties) {
        return new DeferredThreadAsyncJobTrigger(immediate, timer.executor(), clock, Math.max(1, properties.triggerExecutor().queueCapacity()));
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobThreadRescheduleHook.class)
    public AsyncJobThreadRescheduleHook asyncJobThreadRescheduleHook(
            @Qualifier("asyncJobTrigger") ObjectProvider<AsyncJobTrigger> trigger, ObjectProvider<DeferredThreadAsyncJobTrigger> wakeups) {
        return new AsyncJobThreadRescheduleHook(trigger::getObject, wakeups::getObject);
    }

    @Bean
    @ConditionalOnBean(AsyncJobMessagePublisher.class)
    @ConditionalOnMissingBean(MqAsyncJobTrigger.class)
    public MqAsyncJobTrigger mqAsyncJobTrigger(AsyncJobMessagePublisher publisher) {
        return new MqAsyncJobTrigger(publisher);
    }

    @Bean("asyncJobTrigger")
    @ConditionalOnMissingBean(name = "asyncJobTrigger")
    public AsyncJobTrigger asyncJobTrigger(
            ObjectProvider<DeferredThreadAsyncJobTrigger> threadPoolTrigger,
            ObjectProvider<MqAsyncJobTrigger> mqTrigger
    ) {
        List<AsyncJobTrigger> triggers = Stream.concat(
                Stream.of(AsyncJobTrigger.scheduled(), AsyncJobTrigger.manual()),
                Stream.concat(threadPoolTrigger.stream(), mqTrigger.stream()))
                .map(AsyncJobTrigger.class::cast)
                .toList();
        return new SpringTransactionAwareAsyncJobTrigger(new CompositeAsyncJobTrigger(triggers));
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobService.class)
    public AsyncJobService asyncJobService(
            AsyncJobRepository repository,
            Clock clock,
            @Qualifier("asyncJobTrigger") AsyncJobTrigger trigger,
            ObjectProvider<AsyncJobMetrics> metrics
    ) {
        return new AsyncJobService(
                repository,
                MybatisPlusIdGenerator::nextId,
                clock,
                trigger,
                metrics.getIfAvailable(AsyncJobMetrics::noop)
        );
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobProgressService.class)
    public AsyncJobProgressService asyncJobProgressService(AsyncJobRepository repository, Clock clock) {
        return new AsyncJobProgressService(repository, clock);
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobResultWritebackProcessor.class)
    public AsyncJobResultWritebackProcessor asyncJobResultWritebackProcessor(
            AsyncJobRepository repository,
            List<AsyncJobResultWritebackHandler> handlers,
            AsyncJobResultTransitionService transitionService,
            ObjectProvider<AsyncJobWritebackTokenService> tokens,
            ObjectProvider<ObjectMapper> objectMapper,
            Clock clock
    ) {
        return new AsyncJobResultWritebackProcessor(repository, handlers, transitionService, tokens::getIfAvailable,
                objectMapper.getIfAvailable(tools.jackson.databind.json.JsonMapper::new), clock);
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobWaitingCallbackPreparationRegistry.class)
    public AsyncJobWaitingCallbackPreparationRegistry asyncJobWaitingCallbackPreparationRegistry(
            List<AsyncJobWaitingCallbackPreparationHook> hooks
    ) {
        return new AsyncJobWaitingCallbackPreparationRegistry(hooks);
    }

    @Bean
    @ConditionalOnBean(PlatformTransactionManager.class)
    @ConditionalOnMissingBean(AsyncJobWaitingCallbackPreparationCoordinator.class)
    public AsyncJobWaitingCallbackPreparationCoordinator asyncJobWaitingCallbackPreparationCoordinator(
            AsyncJobRepository repository,
            AsyncJobWaitingCallbackPreparationRegistry registry,
            AsyncJobResultTransitionService transitionService,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        return new TransactionalAsyncJobWaitingCallbackPreparationService(
                repository,
                registry,
                transitionService,
                clock,
                new TransactionTemplate(transactionManager)
        );
    }

    @Bean
    @ConditionalOnBean(PlatformTransactionManager.class)
    @ConditionalOnMissingBean(TransactionalAsyncJobCancellationService.class)
    public TransactionalAsyncJobCancellationService transactionalAsyncJobCancellationService(
            AsyncJobRepository repository,
            AsyncJobWaitingCallbackPreparationRegistry registry,
            AsyncJobResultTransitionService transitionService,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        return new TransactionalAsyncJobCancellationService(
                repository,
                registry,
                transitionService,
                clock,
                new TransactionTemplate(transactionManager)
        );
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobCancellationProbe.class)
    public AsyncJobCancellationProbe asyncJobCancellationProbe(AsyncJobRepository repository) {
        return new RepositoryAsyncJobCancellationProbe(repository);
    }

    @Bean
    @ConditionalOnBean(PlatformTransactionManager.class)
    @ConditionalOnMissingBean(AsyncJobLocalExecutionUseCase.class)
    public AsyncJobLocalExecutionUseCase asyncJobLocalExecutionUseCase(
            AsyncJobResultWritebackProcessor processor, Clock clock, PlatformTransactionManager transactionManager) {
        return new TransactionalAsyncJobLocalExecutionService(
                processor, clock, new TransactionTemplate(transactionManager));
    }

    @Bean
    @ConditionalOnBean(PlatformTransactionManager.class)
    @ConditionalOnMissingBean(AsyncJobWritebackUseCase.class)
    public AsyncJobWritebackUseCase asyncJobWritebackUseCase(
            AsyncJobResultWritebackProcessor processor,
            AsyncJobProgressService progressService,
            Clock clock,
            PlatformTransactionManager transactionManager,
            @Qualifier("asyncJobTrigger") AsyncJobTrigger trigger
    ) {
        return new TransactionalAsyncJobResultWritebackService(
                processor,
                progressService,
                clock,
                new TransactionTemplate(transactionManager),
                trigger
        );
    }

    @Bean
    @Conditional(WritebackTokenConfiguredCondition.class)
    @ConditionalOnMissingBean(AsyncJobWritebackTokenService.class)
    public AsyncJobWritebackTokenService asyncJobWritebackTokenService(
            ObjectMapper objectMapper,
            Clock clock,
            AsyncTaskProperties properties,
            AsyncJobWritebackTokenClassifier tokenClassifier
    ) {
        AsyncTaskProperties.WritebackToken tokenProperties = properties.writebackToken();
        return new HmacAsyncJobWritebackTokenService(
                objectMapper,
                clock,
                tokenProperties.activeKeyId(),
                tokenProperties.keys(),
                tokenProperties.ttl(),
                tokenProperties.clockSkew(),
                tokenClassifier
        );
    }

    @Bean
    @ConditionalOnMissingBean(ResumableStepExecutor.class)
    public ResumableStepExecutor resumableStepExecutor(
            AsyncJobRepository repository,
            AsyncJobProgressService progressService
    ) {
        return new ResumableStepExecutor(repository, progressService);
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobControlService.class)
    public AsyncJobControlService asyncJobControlService(
            AsyncJobRepository repository,
            Clock clock,
            @Qualifier("asyncJobTrigger") AsyncJobTrigger trigger,
            AsyncJobResultTransitionService transitionService,
            ObjectProvider<TransactionalAsyncJobCancellationService> cancellationService,
            ObjectProvider<io.saasforge.asynctask.port.AsyncJobRetryGuard> retryGuards
    ) {
        TransactionalAsyncJobCancellationService transactionalCancellation = cancellationService.getIfAvailable();
        return new AsyncJobControlService(repository, clock, trigger,
                transactionalCancellation == null ? null : transactionalCancellation::cancel,
                transitionService, () -> retryGuards.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobScheduler.class)
    public AsyncJobScheduler asyncJobScheduler(AsyncJobWorker worker,
            ObjectProvider<io.saasforge.asynctask.port.AsyncJobReconciliationContributor> contributors,
            AsyncJobExecutionRouter executionRouter, @Qualifier("asyncJobTrigger") AsyncJobTrigger trigger) {
        return new AsyncJobScheduler(worker, contributors.orderedStream().toList(), executionRouter, trigger);
    }

    static final class WritebackTokenConfiguredCondition implements Condition {

        private static final String PREFIX = "saasforge.async-task.writeback-token";

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            Binder binder = Binder.get(context.getEnvironment());
            String activeKeyId = binder.bind(PREFIX + ".active-key-id", String.class).orElse("");
            if (activeKeyId.isBlank()) {
                return false;
            }
            Map<String, String> keys = binder.bind(
                    PREFIX + ".keys",
                    Bindable.mapOf(String.class, String.class)
            ).orElse(Collections.emptyMap());
            String activeKey = keys.get(activeKeyId);
            return activeKey != null && !activeKey.isBlank();
        }
    }
}
