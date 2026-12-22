package io.saasforge.scheduledtask.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.port.AsyncJobHook;
import io.saasforge.scheduledtask.adapter.asynctask.AsyncJobDueJobScheduledTaskHandler;
import io.saasforge.scheduledtask.adapter.asynctask.ScheduledTaskAsyncJobHook;
import io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity;
import io.saasforge.scheduledtask.adapter.scheduler.spring.ScheduledTaskBootstrap;
import io.saasforge.scheduledtask.adapter.scheduler.spring.ScheduledTaskSpringRegistryReconciler;
import io.saasforge.scheduledtask.adapter.scheduler.spring.SpringScheduledTaskSchedulerAdapter;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefaults;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskHandlerRegistry;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskSchedulerAdapter;
import io.saasforge.httpclient.core.service.HttpInvocationService;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ScheduledTaskRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner runtimeContextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ScheduledTaskRuntimeAutoConfiguration.class))
            .withBean(ScheduledTaskDefinitionRepository.class, () -> mock(ScheduledTaskDefinitionRepository.class))
            .withBean(ScheduledTaskScheduleRepository.class, () -> mock(ScheduledTaskScheduleRepository.class))
            .withBean(ScheduledTaskTriggerRecordRepository.class, () -> mock(ScheduledTaskTriggerRecordRepository.class));

    @Test
    void registersRuntimeServicesWhenRepositoriesExist() {
        runtimeContextRunner.run(context -> {
            assertThat(context).hasSingleBean(Clock.class);
            assertThat(context).hasSingleBean(ScheduledTaskDefaults.class);
            assertThat(context).hasSingleBean(ScheduledTaskHandlerRegistry.class);
            assertThat(context).hasSingleBean(ScheduledTaskDefinitionService.class);
            assertThat(context).hasSingleBean(ScheduledTaskScheduleService.class);
            assertThat(context).hasSingleBean(ScheduledTaskTriggerOrchestrator.class);
            assertThat(context).hasSingleBean(AsyncJobHook.class);
            assertThat(context).hasSingleBean(ScheduledTaskAsyncJobHook.class);
        });
    }

    @Test
    void bindsConfiguredDefaultSchedulerType() {
        runtimeContextRunner
                .withPropertyValues("saasforge.scheduled-task.default-scheduler-type=XXL_JOB")
                .run(context -> assertThat(context.getBean(ScheduledTaskDefaults.class).schedulerType())
                        .isEqualTo(ScheduledTaskSchedulerType.XXL_JOB));
    }

    @Test
    void registersGenericAsyncJobScannerHandlerWhenAsyncJobSchedulerExists() {
        runtimeContextRunner
                .withBean(AsyncJobScheduler.class, () -> mock(AsyncJobScheduler.class))
                .withPropertyValues(
                        "saasforge.scheduled-task.async-job-scanner.fixed-delay=45s",
                        "saasforge.scheduled-task.async-job-scanner.max-jobs-per-run=12"
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(AsyncJobDueJobScheduledTaskHandler.class);
                    AsyncJobDueJobScheduledTaskHandler handler =
                            context.getBean(AsyncJobDueJobScheduledTaskHandler.class);
                    assertThat(handler.definition().defaultFixedDelay()).isEqualTo(java.time.Duration.ofSeconds(45));
                    assertThat(handler.definition().defaultPayload()).containsEntry("maxJobsPerRun", 12);
                    assertThat(context.getBean(ScheduledTaskHandlerRegistry.class)
                            .find(AsyncJobDueJobScheduledTaskHandler.HANDLER_KEY)).isPresent();
                });
    }

    @Test
    void doesNotRegisterRuntimeServicesWithoutRepositories() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ScheduledTaskRuntimeAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).doesNotHaveBean(ScheduledTaskDefinitionService.class);
                    assertThat(context).doesNotHaveBean(ScheduledTaskTriggerOrchestrator.class);
                });
    }

    @Test
    void registersSpringSchedulerAndHttpCallbackBeansWhenRuntimeExists() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ScheduledTaskNodeAutoConfiguration.class, ScheduledTaskSpringSchedulerAutoConfiguration.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(io.saasforge.httpclient.core.service.HttpInvocationService.class, () -> mock(io.saasforge.httpclient.core.service.HttpInvocationService.class))
                .withBean(ScheduledTaskTriggerOrchestrator.class, () -> mock(ScheduledTaskTriggerOrchestrator.class))
                .withBean(ScheduledTaskDefinitionService.class, () -> mock(ScheduledTaskDefinitionService.class))
                .withBean(ScheduledTaskScheduleService.class, () -> mock(ScheduledTaskScheduleService.class))
                .withBean(ScheduledTaskScheduleRepository.class, () -> mock(ScheduledTaskScheduleRepository.class))
                .withBean(ScheduledTaskTriggerRecordRepository.class, () -> mock(ScheduledTaskTriggerRecordRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(TaskScheduler.class);
                    assertThat(context).hasSingleBean(ScheduledTaskSchedulerAdapter.class);
                    assertThat(context).hasSingleBean(SpringScheduledTaskSchedulerAdapter.class);
                    assertThat(context).hasSingleBean(ScheduledTaskNodeIdentity.class);
                    assertThat(context).hasSingleBean(ScheduledTaskSpringRegistryReconciler.class);
                    assertThat(context).hasSingleBean(ScheduledTaskBootstrap.class);
                    assertThat(context).hasSingleBean(HttpInvocationService.class);
                    assertThat(context).hasSingleBean(io.saasforge.scheduledtask.port.ScheduledHttpExecutionContextResolver.class);
                    org.assertj.core.api.Assertions.assertThatThrownBy(() -> context.getBean(
                            io.saasforge.scheduledtask.port.ScheduledHttpExecutionContextResolver.class)
                            .resolve(mock(io.saasforge.asynctask.core.AsyncJob.class)))
                            .hasMessage("HTTP_SYSTEM_CONTEXT_UNAVAILABLE");
                });
    }
}
