package io.saasforge.app.agent.schedule;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.service.ScheduledTaskExecutionContext;
import io.saasforge.scheduledtask.core.service.ScheduledTaskRequester;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;

import java.time.Instant;
import java.util.Objects;

/** Executes the short Agent schedule dispatch through durable Async Job retry semantics. */
public final class AgentScheduleAsyncJobHandler implements AsyncJobHandler {

    private final ScheduledTaskScheduleService schedules;
    private final AgentRunScheduledTaskHandler dispatcher;

    public AgentScheduleAsyncJobHandler(
            ScheduledTaskScheduleService schedules,
            AgentRunScheduledTaskHandler dispatcher
    ) {
        this.schedules = Objects.requireNonNull(schedules, "schedules must not be null");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
    }

    @Override
    public String jobType() {
        return AgentRunScheduledTaskHandler.HANDLER_KEY;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        try {
            Long scheduleId = positiveLong(job.payload().get("scheduleId"), "scheduleId");
            Long triggerRecordId = positiveLong(job.payload().get("triggerRecordId"), "triggerRecordId");
            Instant scheduledFireAt = Instant.parse(requiredText(job.payload().get("scheduledFireAt"), "scheduledFireAt"));
            ScheduledTaskSchedule schedule = schedules.get(job.tenantId(), scheduleId);
            if (!job.sourceAppId().equals(schedule.sourceAppId())) {
                return AsyncJobResult.permanentFailure("AGENT_SCHEDULE_APP_MISMATCH");
            }
            var result = dispatcher.executeDirect(new ScheduledTaskExecutionContext(
                    schedule,
                    triggerRecordId,
                    scheduledFireAt,
                    job.payload(),
                    new ScheduledTaskRequester(job.requestedBy().actorType(), job.requestedBy().actorId())
            ));
            return AsyncJobResult.success(result.summary());
        } catch (IllegalArgumentException exception) {
            return AsyncJobResult.permanentFailure(safeMessage(exception));
        } catch (RuntimeException exception) {
            return AsyncJobResult.failure(safeMessage(exception));
        }
    }

    private static Long positiveLong(Object value, String field) {
        try {
            long parsed = Long.parseLong(Objects.toString(value, ""));
            if (parsed > 0L) {
                return parsed;
            }
        } catch (NumberFormatException ignored) {
            // Stable error below.
        }
        throw new IllegalArgumentException(field + " must be positive");
    }

    private static String requiredText(Object value, String field) {
        String text = Objects.toString(value, "").trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return text;
    }

    private static String safeMessage(RuntimeException exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }
}
