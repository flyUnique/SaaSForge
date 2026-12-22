package io.saasforge.scheduledtask.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.HttpXxlJobAdminClient;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.ScheduledTaskXxlJobProperties;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.XxlJobAdminClient;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.XxlJobScheduleSynchronizer;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.XxlJobScheduledTaskHandler;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.XxlJobScheduledTaskSchedulerAdapter;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import com.xxl.job.core.executor.impl.XxlJobSpringExecutor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

import java.net.http.HttpClient;
import java.time.Clock;

@AutoConfiguration(after = ScheduledTaskSpringSchedulerAutoConfiguration.class)
@ConditionalOnClass(XxlJobSpringExecutor.class)
@ConditionalOnBean(ScheduledTaskTriggerOrchestrator.class)
@ConditionalOnProperty(prefix = "saasforge.scheduled-task.xxl-job", name = "enabled", havingValue = "true")
public class ScheduledTaskXxlJobAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(XxlJobScheduledTaskHandler.class)
    public XxlJobScheduledTaskHandler xxlJobScheduledTaskHandler(
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskTriggerOrchestrator orchestrator,
            ScheduledTaskNodeIdentity nodeIdentity,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        return new XxlJobScheduledTaskHandler(schedules, orchestrator, nodeIdentity, clock, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(XxlJobAdminClient.class)
    public XxlJobAdminClient xxlJobAdminClient(
            ScheduledTaskXxlJobProperties properties,
            ObjectMapper objectMapper,
            XxlJobConfigurationValidator validator
    ) {
        return new HttpXxlJobAdminClient(HttpClient.newBuilder().build(), objectMapper, properties);
    }

    @Bean
    @ConditionalOnMissingBean(XxlJobScheduleSynchronizer.class)
    public XxlJobScheduleSynchronizer xxlJobScheduleSynchronizer(
            XxlJobAdminClient admin,
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskXxlJobProperties properties,
            Clock clock
    ) {
        return new XxlJobScheduleSynchronizer(admin, schedules, properties, clock);
    }

    @Bean
    @ConditionalOnMissingBean(XxlJobScheduledTaskSchedulerAdapter.class)
    public XxlJobScheduledTaskSchedulerAdapter xxlJobScheduledTaskSchedulerAdapter(
            XxlJobScheduleSynchronizer synchronizer
    ) {
        return new XxlJobScheduledTaskSchedulerAdapter(synchronizer);
    }

    @Bean
    @ConditionalOnMissingBean(XxlJobSpringExecutor.class)
    public XxlJobSpringExecutor xxlJobSpringExecutor(
            ScheduledTaskXxlJobProperties properties,
            XxlJobConfigurationValidator validator
    ) {
        XxlJobSpringExecutor executor = new XxlJobSpringExecutor();
        executor.setAdminAddresses(properties.getAdmin().getAddresses());
        executor.setAppname(properties.getExecutor().getAppname());
        executor.setAddress(properties.getExecutor().getAddress());
        executor.setIp(properties.getExecutor().getIp());
        executor.setPort(properties.getExecutor().getPort());
        executor.setAccessToken(properties.getExecutor().getAccessToken());
        executor.setLogPath(properties.getExecutor().getLogPath());
        executor.setLogRetentionDays(properties.getExecutor().getLogRetentionDays());
        return executor;
    }

}
