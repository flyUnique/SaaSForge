package io.saasforge.scheduledtask.adapter.http;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.security.ExecutionScope;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class ScheduledHttpCallbackAsyncJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = "scheduled-http-callback";

    private final io.saasforge.httpclient.core.service.HttpCallbackExecutor executor;
    private final ObjectMapper objectMapper;
    private final ScheduledTaskTriggerRecordRepository triggers;
    private final Clock clock;
    private final io.saasforge.scheduledtask.port.ScheduledHttpExecutionContextResolver contexts;

    public ScheduledHttpCallbackAsyncJobHandler(
            io.saasforge.httpclient.core.service.HttpInvocationService invocations,
            ObjectMapper objectMapper,
            ScheduledTaskTriggerRecordRepository triggers,
            Clock clock, io.saasforge.scheduledtask.port.ScheduledHttpExecutionContextResolver contexts) {
        this.executor = new io.saasforge.httpclient.core.service.HttpCallbackExecutor(Objects.requireNonNull(invocations));
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.triggers = Objects.requireNonNull(triggers);
        this.clock = Objects.requireNonNull(clock);
        this.contexts = Objects.requireNonNull(contexts);
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        try {
            if (job.executionScope() != ExecutionScope.APP || !JOB_TYPE.equals(job.jobType()) || !"scheduled_task".equals(job.bizType()))
                throw new IllegalArgumentException("HTTP_CALLBACK_SCOPE_INVALID");
            Long scheduleId = LongValueContract.positiveString(job.bizId(), "schedule business reference");
            var bindings = triggers.findRunningByAsyncJobId(job.tenantId(), job.sourceAppId(), job.jobId());
            // Submission can wake the Worker before the producer persists the job binding.
            if (bindings.isEmpty()) {
                return AsyncJobResult.rescheduleAtPreservingRetryBudget(
                        clock.instant().plusSeconds(1), Map.of("bindingStatus", "PENDING"));
            }
            if (bindings.size() != 1) throw new IllegalArgumentException("HTTP_CALLBACK_BINDING_INVALID");
            var binding = bindings.getFirst();
            if (binding.executionScope() != ExecutionScope.APP || binding.status() != ScheduledTaskTriggerStatus.RUNNING
                    || !job.tenantId().equals(binding.tenantId()) || !job.sourceAppId().equals(binding.sourceAppId())
                    || !job.jobId().equals(binding.asyncJobId()) || !scheduleId.equals(binding.scheduleId())) {
                throw new IllegalArgumentException("HTTP_CALLBACK_BINDING_INVALID");
            }
            Long profileId = LongValueContract.positiveString(job.payload().get("profileId"), "profileId");
            return executor.execute(
                    new io.saasforge.httpclient.core.model.HttpCallContext(contexts.resolve(job), "async-job:" + job.jobId()),
                    new io.saasforge.httpclient.core.model.HttpCallRequest(profileId,
                            text(job.payload().get("path"), "path"), text(job.payload().get("method"), "method"),
                            headers(job.payload().get("headers")), body(job.payload().get("body")).getBytes(StandardCharsets.UTF_8)));
        } catch (io.saasforge.httpclient.core.model.HttpCallException ex) {
            return AsyncJobResult.permanentFailure(ex.errorCode(), ex.statusCode() == null ? Map.of() : Map.of("statusCode", ex.statusCode()));
        } catch (IllegalArgumentException | JacksonException ex) {
            return AsyncJobResult.permanentFailure("HTTP_CALLBACK_REQUEST_INVALID");
        } catch (Exception ex) {
            return AsyncJobResult.permanentFailure("HTTP_OUTCOME_UNKNOWN");
        }
    }

    private String body(Object value) throws JacksonException {
        if (value == null) {
            return "";
        }
        if (value instanceof String text) {
            return text;
        }
        return objectMapper.writeValueAsString(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> headers(Object value) {
        if (value == null) {
            return new LinkedHashMap<>();
        }
        if (!(value instanceof Map<?, ?> raw)) {
            throw new IllegalArgumentException("headers must be an object");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        raw.forEach((key, headerValue) -> headers.put(
                text(key, "header name"),
                text(headerValue, "header value")
        ));
        return headers;
    }

    private static String text(Object value, String field) {
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        throw new IllegalArgumentException(field + " is required");
    }

}
