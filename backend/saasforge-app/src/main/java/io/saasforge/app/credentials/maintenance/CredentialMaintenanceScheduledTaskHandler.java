package io.saasforge.app.credentials.maintenance;

import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.security.ExecutionScope;

import java.util.Map;
import java.util.Set;

public final class CredentialMaintenanceScheduledTaskHandler implements ScheduledTaskHandler {
    public static final String TASK_CODE = "credential-secret-maintenance";

    @Override
    public ExecutionScope executionScope() {
        return ExecutionScope.PLATFORM;
    }

    @Override
    public String handlerKey() {
        return CredentialMaintenanceAsyncJobHandler.JOB_TYPE;
    }

    @Override
    public ScheduledTaskDefinitionDescriptor definition() {
        return new ScheduledTaskDefinitionDescriptor(TASK_CODE, "过期认证凭据维护", ScheduledTaskSource.CODE_REGISTERED,
                handlerKey(), ScheduledTaskExecutionMode.ASYNC_JOB, ScheduledTaskScheduleType.CRON,
                "0 40 3 * * *", null, "Asia/Shanghai", Map.of(), Map.of(), false);
    }

    @Override
    public Set<ScheduledTaskExecutionMode> supportedExecutionModes() {
        return Set.of(ScheduledTaskExecutionMode.ASYNC_JOB);
    }

    @Override
    public ScheduledTaskMisfirePolicy defaultMisfirePolicy() {
        return ScheduledTaskMisfirePolicy.SKIP;
    }
}
