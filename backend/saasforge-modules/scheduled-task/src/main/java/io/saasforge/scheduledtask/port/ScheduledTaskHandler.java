package io.saasforge.scheduledtask.port;

import io.saasforge.security.ExecutionScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDirectResult;
import io.saasforge.scheduledtask.core.service.ScheduledTaskExecutionContext;

import java.time.Duration;
import java.util.Set;

public interface ScheduledTaskHandler {

    default ExecutionScope executionScope() {
        return ExecutionScope.APP;
    }

    String handlerKey();

    ScheduledTaskDefinitionDescriptor definition();

    default Set<Long> defaultScheduleAppIds() {
        return Set.of();
    }

    default boolean supportsApp(Long appId) {
        return appId != null;
    }

    default boolean autoCreateDefaultSchedule() {
        return true;
    }

    Set<ScheduledTaskExecutionMode> supportedExecutionModes();

    default int defaultMaxAttempts() {
        return 3;
    }

    default Duration defaultTimeout() {
        return Duration.ofMinutes(10);
    }

    default ScheduledTaskMisfirePolicy defaultMisfirePolicy() {
        return ScheduledTaskMisfirePolicy.FIRE_ONCE;
    }

    default ScheduledTaskDirectResult executeDirect(ScheduledTaskExecutionContext context) {
        throw new UnsupportedOperationException("scheduled task handler does not support direct execution");
    }
}
