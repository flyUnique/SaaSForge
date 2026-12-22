package io.saasforge.scheduledtask.adapter.scheduler.spring;

import io.saasforge.security.TenantIds;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskSchedulerAdapter;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextRefreshedEvent;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class ScheduledTaskBootstrap implements ApplicationListener<ContextRefreshedEvent> {

    private final ScheduledTaskDefinitionService definitions;
    private final ScheduledTaskScheduleService scheduleService;
    private final ScheduledTaskScheduleRepository schedules;
    private final Map<io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType, ScheduledTaskSchedulerAdapter> adapters;
    private final boolean enabled;

    public ScheduledTaskBootstrap(
            ScheduledTaskDefinitionService definitions,
            ScheduledTaskScheduleService scheduleService,
            ScheduledTaskScheduleRepository schedules,
            List<ScheduledTaskSchedulerAdapter> adapters
    ) {
        this(definitions, scheduleService, schedules, adapters, true);
    }

    public ScheduledTaskBootstrap(
            ScheduledTaskDefinitionService definitions,
            ScheduledTaskScheduleService scheduleService,
            ScheduledTaskScheduleRepository schedules,
            List<ScheduledTaskSchedulerAdapter> adapters,
            boolean enabled
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions must not be null");
        this.scheduleService = Objects.requireNonNull(scheduleService, "scheduleService must not be null");
        this.schedules = Objects.requireNonNull(schedules, "schedules must not be null");
        this.adapters = adapters.stream()
                .collect(Collectors.toUnmodifiableMap(ScheduledTaskSchedulerAdapter::schedulerType, Function.identity()));
        this.enabled = enabled;
    }

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        if (!enabled) {
            return;
        }
        definitions.registerGlobalCodeDefinitions()
                .stream()
                .filter(definitions::shouldAutoCreateDefaultSchedule)
                .forEach(definition -> scheduleService.ensureDefaultEnabledSchedule(
                        TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                        definition,
                        definitions.defaultScheduleSourceAppId(definition),
                        definitions.executionScope(definition)
                ));
        for (ScheduledTaskSchedule schedule : schedules.findEnabled()) {
            ScheduledTaskSchedulerAdapter adapter = adapters.get(schedule.schedulerType());
            if (adapter != null) {
                adapter.refresh(schedule);
            }
        }
    }
}
