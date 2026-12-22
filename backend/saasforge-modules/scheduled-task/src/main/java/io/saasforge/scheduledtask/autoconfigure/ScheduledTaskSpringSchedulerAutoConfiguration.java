package io.saasforge.scheduledtask.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.adapter.http.ScheduledHttpCallbackAsyncJobHandler;
import io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity;
import io.saasforge.scheduledtask.adapter.scheduler.spring.ScheduledTaskBootstrap;
import io.saasforge.scheduledtask.adapter.scheduler.spring.ScheduledTaskSpringRegistryReconciler;
import io.saasforge.scheduledtask.adapter.scheduler.spring.SpringScheduledTaskSchedulerAdapter;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskSchedulerAdapter;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

@AutoConfiguration(after = {ScheduledTaskRuntimeAutoConfiguration.class, ScheduledTaskNodeAutoConfiguration.class})
@EnableConfigurationProperties(ScheduledTaskRuntimeProperties.class)
@ConditionalOnBean(ScheduledTaskTriggerOrchestrator.class)
public class ScheduledTaskSpringSchedulerAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(TaskScheduler.class)
    public TaskScheduler scheduledTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(4);
        scheduler.setThreadNamePrefix("saasforge-scheduled-task-");
        scheduler.initialize();
        return scheduler;
    }

    @Bean
    @ConditionalOnMissingBean(SpringScheduledTaskSchedulerAdapter.class)
    public SpringScheduledTaskSchedulerAdapter springScheduledTaskSchedulerAdapter(
            TaskScheduler scheduledTaskScheduler,
            ScheduledTaskTriggerOrchestrator orchestrator,
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskNodeIdentity nodeIdentity,
            Clock clock
    ) {
        return new SpringScheduledTaskSchedulerAdapter(scheduledTaskScheduler, orchestrator, schedules, nodeIdentity, clock);
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskBootstrap.class)
    public ScheduledTaskBootstrap scheduledTaskBootstrap(
            ScheduledTaskDefinitionService definitions,
            ScheduledTaskScheduleService scheduleService,
            ScheduledTaskScheduleRepository schedules,
            List<ScheduledTaskSchedulerAdapter> adapters,
            ScheduledTaskRuntimeProperties properties
    ) {
        return new ScheduledTaskBootstrap(
                definitions,
                scheduleService,
                schedules,
                adapters,
                properties.isBootstrapEnabled()
        );
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskSpringRegistryReconciler.class)
    public ScheduledTaskSpringRegistryReconciler scheduledTaskSpringRegistryReconciler(
            ScheduledTaskScheduleRepository schedules,
            SpringScheduledTaskSchedulerAdapter adapter,
            TaskScheduler scheduledTaskScheduler,
            Environment environment
    ) {
        return new ScheduledTaskSpringRegistryReconciler(
                schedules,
                adapter,
                scheduledTaskScheduler,
                Duration.ofSeconds(15),
                registryReconcilerEnabled(environment)
        );
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.scheduledtask.port.ScheduledHttpExecutionContextResolver.class)
    public io.saasforge.scheduledtask.port.ScheduledHttpExecutionContextResolver scheduledHttpExecutionContextResolver() {
        return job -> { throw new IllegalStateException("HTTP_SYSTEM_CONTEXT_UNAVAILABLE"); };
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledHttpCallbackAsyncJobHandler.class)
    public ScheduledHttpCallbackAsyncJobHandler scheduledHttpCallbackAsyncJobHandler(
            io.saasforge.httpclient.core.service.HttpInvocationService invocations, ObjectMapper objectMapper,
            io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository triggers, Clock clock,
            io.saasforge.scheduledtask.port.ScheduledHttpExecutionContextResolver contexts) {
        return new ScheduledHttpCallbackAsyncJobHandler(invocations, objectMapper, triggers, clock, contexts);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean registryReconcilerEnabled(Environment environment) {
        String configured = environment.getProperty("saasforge.scheduled-task.registry-reconciler.enabled");
        if (hasText(configured)) {
            return Boolean.parseBoolean(configured);
        }
        return !hasText(environment.getProperty("org.springframework.boot.test.context.SpringBootTestContextBootstrapper"));
    }
}
