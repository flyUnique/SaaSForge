package io.saasforge.scheduledtask.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.scheduledtask.adapter.asynctask.AsyncJobDueJobScheduledTaskHandler;
import io.saasforge.scheduledtask.adapter.asynctask.ScheduledTaskAsyncJobHook;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefaults;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskHandlerRegistry;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

@AutoConfiguration(after = {ScheduledTaskPersistenceAutoConfiguration.class, io.saasforge.httpclient.autoconfigure.HttpClientPersistenceAutoConfiguration.class})
@EnableConfigurationProperties(ScheduledTaskRuntimeProperties.class)
@ConditionalOnBean({
        ScheduledTaskDefinitionRepository.class,
        ScheduledTaskScheduleRepository.class,
        ScheduledTaskTriggerRecordRepository.class
})
public class ScheduledTaskRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskHandlerRegistry.class)
    public ScheduledTaskHandlerRegistry scheduledTaskHandlerRegistry(List<ScheduledTaskHandler> handlers) {
        return new ScheduledTaskHandlerRegistry(handlers);
    }

    @Bean
    @ConditionalOnBean(AsyncJobScheduler.class)
    @ConditionalOnMissingBean(AsyncJobDueJobScheduledTaskHandler.class)
    public AsyncJobDueJobScheduledTaskHandler asyncJobDueJobScheduledTaskHandler(
            AsyncJobScheduler scheduler,
            ScheduledTaskRuntimeProperties properties
    ) {
        return new AsyncJobDueJobScheduledTaskHandler(scheduler, properties);
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskDefaults.class)
    public ScheduledTaskDefaults scheduledTaskDefaults(ScheduledTaskRuntimeProperties properties) {
        return new ScheduledTaskDefaults(properties.getDefaultSchedulerType());
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskDefinitionService.class)
    public ScheduledTaskDefinitionService scheduledTaskDefinitionService(
            ScheduledTaskDefinitionRepository repository,
            ScheduledTaskHandlerRegistry handlers,
            Clock clock
    ) {
        return new ScheduledTaskDefinitionService(repository, handlers, MybatisPlusIdGenerator::nextId, clock);
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskScheduleService.class)
    public ScheduledTaskScheduleService scheduledTaskScheduleService(
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskDefinitionRepository definitions,
            ScheduledTaskHandlerRegistry handlers,
            ScheduledTaskDefaults defaults,
            Clock clock,
            ObjectProvider<io.saasforge.httpclient.port.HttpEndpointProfileRepository> httpProfiles
    ) {
        return new ScheduledTaskScheduleService(
                schedules,
                definitions,
                MybatisPlusIdGenerator::nextId,
                clock,
                handlers,
                defaults,
                httpProfiles.getIfAvailable()
        );
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskTriggerOrchestrator.class)
    public ScheduledTaskTriggerOrchestrator scheduledTaskTriggerOrchestrator(
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskDefinitionRepository definitions,
            ScheduledTaskTriggerRecordRepository triggerRecords,
            ScheduledTaskHandlerRegistry handlers,
            ObjectProvider<AsyncJobService> asyncJobService,
            ObjectProvider<AsyncJobRepository> asyncJobRepository,
            ObjectProvider<org.springframework.transaction.PlatformTransactionManager> transactionManagers,
            Clock clock
    ) {
        return new ScheduledTaskTriggerOrchestrator(
                schedules,
                definitions,
                triggerRecords,
                handlers,
                Optional.ofNullable(asyncJobService.getIfAvailable()),
                Optional.ofNullable(asyncJobRepository.getIfAvailable()),
                MybatisPlusIdGenerator::nextId,
                clock,
                transactionManagers.getIfAvailable() == null
                        ? org.springframework.transaction.support.TransactionOperations.withoutTransaction()
                        : new org.springframework.transaction.support.TransactionTemplate(transactionManagers.getObject())
        );
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskAsyncJobHook.class)
    public AsyncJobHook scheduledTaskAsyncJobHook(
            ScheduledTaskTriggerRecordRepository triggerRecords,
            Clock clock
    ) {
        return new ScheduledTaskAsyncJobHook(triggerRecords, clock);
    }
}
