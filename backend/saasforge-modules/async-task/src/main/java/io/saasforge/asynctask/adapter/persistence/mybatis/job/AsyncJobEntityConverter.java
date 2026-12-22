package io.saasforge.asynctask.adapter.persistence.mybatis.job;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.ExecutionScope;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class AsyncJobEntityConverter {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<AsyncJobStep>> STEPS_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public AsyncJobEntityConverter(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public AsyncJobEntity toEntity(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        AsyncJobEntity entity = new AsyncJobEntity();
        entity.setJobId(job.jobId());
        entity.setTenantId(job.tenantId());
        entity.setSourceAppId(job.sourceAppId());
        entity.setExecutionScope(job.executionScope().name());
        entity.setRequestedByType(job.requestedBy().actorType().name());
        entity.setRequestedById(job.requestedBy().actorId());
        entity.setJobType(job.jobType());
        entity.setBizType(job.bizType());
        entity.setBizId(job.bizId());
        entity.setIdempotencyKey(job.idempotencyKey());
        entity.setTriggerMode(job.triggerMode().name());
        entity.setTriggerReference(job.triggerReference());
        entity.setPriority(job.priority());
        entity.setStatus(job.status().name());
        entity.setPayload(writeJson(job.payload()));
        entity.setResultPayload(writeJson(job.resultPayload()));
        entity.setStepsPayload(writeJson(job.steps()));
        entity.setMaxAttempts(job.maxAttempts());
        entity.setAttempts(job.attempts());
        entity.setRetryOnTimeout(job.retryOnTimeout());
        entity.setRetryBaselineAttempt(job.retryBaselineAttempt());
        entity.setQueuedTimeoutCount(job.queuedTimeoutCount());
        entity.setProgressPercent(job.progressPercent());
        entity.setProgressDescription(job.progressDescription());
        entity.setLastError(job.lastError());
        entity.setNextRunAt(job.nextRunAt());
        entity.setTimeoutAt(job.timeoutAt());
        entity.setStartedAt(job.startedAt());
        entity.setFinishedAt(job.finishedAt());
        entity.setCancellationRequestedAt(job.cancellationRequestedAt());
        entity.setTraceId(job.traceId());
        entity.setVersionNo(job.versionNo());
        entity.setCreatedAt(job.createdAt());
        entity.setUpdatedAt(job.updatedAt());
        return entity;
    }

    public AsyncJob toDomain(AsyncJobEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return AsyncJob.rehydrate(
                entity.getTenantId(),
                entity.getSourceAppId(),
                entity.getJobId(),
                new AsyncJobRequester(
                        PrincipalType.valueOf(entity.getRequestedByType()),
                        entity.getRequestedById()
                ),
                entity.getJobType(),
                entity.getBizType(),
                entity.getBizId(),
                readJson(entity.getPayload(), MAP_TYPE, Map.of()),
                entity.getMaxAttempts(),
                entity.getIdempotencyKey(),
                AsyncJobTriggerMode.valueOf(entity.getTriggerMode()),
                entity.getPriority(),
                entity.getTimeoutAt(),
                entity.getTraceId(),
                entity.getCreatedAt(),
                readJson(entity.getStepsPayload(), STEPS_TYPE, List.of()),
                AsyncJobStatus.valueOf(entity.getStatus()),
                entity.getAttempts(),
                entity.getProgressPercent(),
                entity.getProgressDescription(),
                readJson(entity.getResultPayload(), MAP_TYPE, Map.of()),
                entity.getLastError(),
                entity.getNextRunAt(),
                entity.getStartedAt(),
                entity.getFinishedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo(),
                entity.getCancellationRequestedAt(),
                entity.isRetryOnTimeout(),
                entity.getRetryBaselineAttempt(),
                entity.getQueuedTimeoutCount(),
                ExecutionScope.valueOf(entity.getExecutionScope()),
                entity.getTriggerReference()
        );
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("Failed to serialize async job payload", ex);
        }
    }

    private <T> T readJson(String value, TypeReference<T> typeReference, T defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return objectMapper.readValue(value, typeReference);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to deserialize async job payload", ex);
        }
    }
}
