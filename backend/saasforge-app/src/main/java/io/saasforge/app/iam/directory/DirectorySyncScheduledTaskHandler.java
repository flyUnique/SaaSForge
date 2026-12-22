package io.saasforge.app.iam.directory;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.application.directory.DirectorySyncApplicationService;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDirectResult;
import io.saasforge.scheduledtask.core.service.ScheduledTaskExecutionContext;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
public final class DirectorySyncScheduledTaskHandler implements ScheduledTaskHandler {
    private final DirectorySyncApplicationService sync;
    private final AppContextResolver apps;
    private final IamTenantService tenants;
    public DirectorySyncScheduledTaskHandler(DirectorySyncApplicationService sync, AppContextResolver apps, IamTenantService tenants) {
        this.sync = Objects.requireNonNull(sync); this.apps = Objects.requireNonNull(apps); this.tenants = Objects.requireNonNull(tenants);
    }
    public String handlerKey() { return "iam-directory-sync-dispatch"; }
    public boolean autoCreateDefaultSchedule() { return false; }
    public Set<ScheduledTaskExecutionMode> supportedExecutionModes() { return Set.of(ScheduledTaskExecutionMode.DIRECT); }
    public Duration defaultTimeout() { return Duration.ofSeconds(30); }
    public ScheduledTaskDefinitionDescriptor definition() {
        return new ScheduledTaskDefinitionDescriptor("iam-directory-sync", "内部用户目录同步", ScheduledTaskSource.CODE_REGISTERED,
                handlerKey(), ScheduledTaskExecutionMode.DIRECT, ScheduledTaskScheduleType.CRON,
                "0 0 2 * * ?", null, "Asia/Shanghai", Map.of("sourceCode", Map.of("type", "string", "required", true)), Map.of(), true);
    }
    public ScheduledTaskDirectResult executeDirect(ScheduledTaskExecutionContext execution) {
        var schedule = execution.schedule();
        if (schedule.executionScope() != ExecutionScope.APP || !execution.payload().keySet().equals(Set.of("sourceCode"))
                || !(execution.payload().get("sourceCode") instanceof String source)) { throw new IllegalArgumentException("DIRECTORY_SCHEDULE_SCOPE_MISMATCH"); }
        var reference = "schedule:" + schedule.id() + ":trigger:" + execution.triggerRecordId();
        var run = sync.startScheduled(apps.requireAppContext(schedule.sourceAppId()), tenants.requireActiveTenantContext(schedule.tenantId()),
                source, reference, reference);
        return new ScheduledTaskDirectResult(Map.of("runId", run.runId().toString(), "jobId", run.jobId().toString()));
    }
}
