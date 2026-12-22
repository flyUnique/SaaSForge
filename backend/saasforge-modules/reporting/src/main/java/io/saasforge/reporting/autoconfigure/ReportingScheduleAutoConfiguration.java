package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.adapter.scheduledtask.ScheduledTaskReportScheduleAdapter;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportSchedulePort;
import io.saasforge.reporting.application.port.ReportScheduleRepository;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.schedule.ReportScheduleApplicationService;
import io.saasforge.scheduledtask.autoconfigure.ScheduledTaskRuntimeAutoConfiguration;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.port.ScheduledTaskSchedulerAdapter;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import io.saasforge.reporting.application.port.ReportReferenceAdmissionPort;
import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;

@AutoConfiguration(after = {ReportingRuntimeAutoConfiguration.class, ScheduledTaskRuntimeAutoConfiguration.class})
@ConditionalOnBean({
        ReportScheduleRepository.class,
        ReportDefinitionRepository.class,
        ReportExecutionRepository.class,
        ReportAccessPolicy.class,
        ReportCanonicalJson.class,
        ScheduledTaskDefinitionService.class,
        ScheduledTaskScheduleService.class,
        ScheduledTaskTriggerOrchestrator.class,
        ScheduledTaskTriggerRecordRepository.class
})
public class ReportingScheduleAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ReportSchedulePort reportSchedulePort(
            ScheduledTaskDefinitionService definitions,
            ScheduledTaskScheduleService schedules,
            ScheduledTaskTriggerOrchestrator triggers,
            ScheduledTaskTriggerRecordRepository triggerRecords,
            List<ScheduledTaskSchedulerAdapter> schedulerAdapters,
            Clock clock,
            io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity node
    ) {
        return new ScheduledTaskReportScheduleAdapter(
                definitions, schedules, triggers, triggerRecords, schedulerAdapters, clock, node);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportScheduleApplicationService reportScheduleApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportDefinitionRepository definitions,
            ReportScheduleRepository schedules,
            ReportExecutionRepository executions,
            ReportSchedulePort schedulePort,
            ReportCanonicalJson canonicalJson,
            Clock clock,
            ObjectProvider<ReportNotificationPort> notifications,
            ObjectProvider<RouteService> routes,
            ObjectProvider<ReportReferenceAdmissionPort> referenceAdmission,
            @Qualifier("reportingIdSupplier") Supplier<Long> idSupplier
    ) {
        return new ReportScheduleApplicationService(
                accessPolicy, definitions, schedules, executions, schedulePort, canonicalJson, clock,
                idSupplier::get, ReportingApplicationAutoConfiguration.lateBoundNotifications(notifications),
                routes::getIfAvailable, referenceAdmission::getIfAvailable);
    }
}
