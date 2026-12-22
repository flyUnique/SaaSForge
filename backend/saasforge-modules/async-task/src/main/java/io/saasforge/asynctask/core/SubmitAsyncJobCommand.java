package io.saasforge.asynctask.core;

import io.saasforge.security.ExecutionScope;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record SubmitAsyncJobCommand(
        Long tenantId,
        Long sourceAppId,
        String jobType,
        String bizType,
        String bizId,
        Map<String, Object> payload,
        int maxAttempts,
        String idempotencyKey,
        AsyncJobTriggerMode triggerMode,
        int priority,
        Duration timeout,
        Instant nextRunAt,
        boolean retryOnTimeout,
        ExecutionScope executionScope,
        String triggerReference
) {

    public SubmitAsyncJobCommand(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            int maxAttempts
    ) {
        this(tenantId, sourceAppId, jobType, bizType, bizId, payload, maxAttempts, null, AsyncJobTriggerMode.SCHEDULED, 0, null);
    }

    public SubmitAsyncJobCommand(Long tenantId, Long sourceAppId, String jobType, String bizType,
            String bizId, Map<String, Object> payload, int maxAttempts, String idempotencyKey,
            AsyncJobTriggerMode triggerMode, int priority, Duration timeout) {
        this(tenantId, sourceAppId, jobType, bizType, bizId, payload, maxAttempts, idempotencyKey,
                triggerMode, priority, timeout, null, false);
    }

    public SubmitAsyncJobCommand(Long tenantId, Long sourceAppId, String jobType, String bizType,
            String bizId, Map<String, Object> payload, int maxAttempts, String idempotencyKey,
            AsyncJobTriggerMode triggerMode, int priority, Duration timeout, Instant nextRunAt) {
        this(tenantId, sourceAppId, jobType, bizType, bizId, payload, maxAttempts, idempotencyKey,
                triggerMode, priority, timeout, nextRunAt, false);
    }

    public SubmitAsyncJobCommand(Long tenantId, Long sourceAppId, String jobType, String bizType,
            String bizId, Map<String, Object> payload, int maxAttempts, String idempotencyKey,
            AsyncJobTriggerMode triggerMode, int priority, Duration timeout, Instant nextRunAt,
            boolean retryOnTimeout) {
        this(tenantId, sourceAppId, jobType, bizType, bizId, payload, maxAttempts, idempotencyKey,
                triggerMode, priority, timeout, nextRunAt, retryOnTimeout, ExecutionScope.APP);
    }

    public SubmitAsyncJobCommand(Long tenantId, Long sourceAppId, String jobType, String bizType,
            String bizId, Map<String,Object> payload, int maxAttempts, String idempotencyKey,
            AsyncJobTriggerMode triggerMode, int priority, Duration timeout, Instant nextRunAt,
            boolean retryOnTimeout, ExecutionScope executionScope) {
        this(tenantId,sourceAppId,jobType,bizType,bizId,payload,maxAttempts,idempotencyKey,triggerMode,priority,
                timeout,nextRunAt,retryOnTimeout,executionScope,null);
    }

    public SubmitAsyncJobCommand withTriggerReference(String reference) {
        return new SubmitAsyncJobCommand(tenantId,sourceAppId,jobType,bizType,bizId,payload,maxAttempts,idempotencyKey,
                triggerMode,priority,timeout,nextRunAt,retryOnTimeout,executionScope,reference);
    }

    public static String validateTriggerReference(AsyncJobTriggerMode mode,String reference) {
        if (reference==null) return null;
        if (mode!=AsyncJobTriggerMode.MQ || !reference.matches("[a-z0-9][a-z0-9._-]{1,127}")) {
            throw new IllegalArgumentException("logical trigger reference requires MQ and a valid registered target code");
        }
        return reference;
    }

    public SubmitAsyncJobCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        Objects.requireNonNull(jobType, "jobType must not be null");
        Objects.requireNonNull(bizType, "bizType must not be null");
        Objects.requireNonNull(bizId, "bizId must not be null");
        payload = Map.copyOf(Objects.requireNonNull(payload, "payload must not be null"));
        triggerMode = triggerMode == null ? AsyncJobTriggerMode.SCHEDULED : triggerMode;
        triggerReference=validateTriggerReference(triggerMode,triggerReference);
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("priority must not be negative");
        }
        if (retryOnTimeout && timeout == null) {
            throw new IllegalArgumentException("retryOnTimeout requires a positive timeout");
        }
        if (timeout != null && (timeout.isZero() || timeout.isNegative())) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }
}
