package io.saasforge.retention.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.retention.application.DataRetentionException;
import io.saasforge.retention.application.RetentionCleanupCoordinator;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionRunSummary;
import io.saasforge.retention.core.RetentionTargetSummary;
import io.saasforge.security.TenantIds;
import io.saasforge.security.ExecutionScope;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class DataRetentionAsyncJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = "data_retention_cleanup";

    private static final Set<String> ALLOWED_PAYLOAD_KEYS = Set.of(
            "dryRun",
            "targetCodes",
            "scheduleId",
            "triggerRecordId",
            "scheduledFireAt",
            "clusterPolicy",
            "nodeId",
            "fireInstanceKey"
    );

    private final RetentionCleanupCoordinator coordinator;

    public DataRetentionAsyncJobHandler(RetentionCleanupCoordinator coordinator) {
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator must not be null");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public boolean supportsExecutionScope(ExecutionScope scope) {
        return scope == ExecutionScope.APP || scope == ExecutionScope.PLATFORM;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        if (!TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(job.tenantId())) {
            return AsyncJobResult.permanentFailure("DATA_RETENTION_PLATFORM_ONLY");
        }
        if (!supportsExecutionScope(job.executionScope())
                || (job.executionScope() == ExecutionScope.APP && (job.sourceAppId() == null || job.sourceAppId() <= 0))
                || (job.executionScope() == ExecutionScope.PLATFORM && job.sourceAppId() != null)) {
            return AsyncJobResult.permanentFailure("DATA_RETENTION_SCOPE_INVALID");
        }
        try {
            RetentionRunRequest request = parseRequest(job.payload());
            RetentionRunSummary summary = coordinator.run(request, job);
            Map<String, Object> payload = safePayload(summary);
            if (summary.failedTargetCount() > 0) {
                return new AsyncJobResult(AsyncJobResultOutcome.FAILED,
                true,
                payload,
                "DATA_RETENTION_TARGET_FAILED",
                null,
                null);
            }
            if (summary.truncated() && !request.dryRun()) {
                return AsyncJobResult.rescheduleAt(summary.finishedAt(), payload);
            }
            return AsyncJobResult.success(payload);
        } catch (DataRetentionException ex) {
            return AsyncJobResult.permanentFailure(ex.errorCode());
        } catch (IllegalArgumentException ex) {
            return AsyncJobResult.permanentFailure("DATA_RETENTION_PAYLOAD_INVALID");
        } catch (RuntimeException ex) {
            return AsyncJobResult.failure("DATA_RETENTION_RUN_FAILED");
        }
    }

    private static RetentionRunRequest parseRequest(Map<String, Object> payload) {
        if (!ALLOWED_PAYLOAD_KEYS.containsAll(payload.keySet())) {
            throw new IllegalArgumentException("unsupported data retention payload key");
        }
        Object dryRunValue = payload.getOrDefault("dryRun", Boolean.FALSE);
        if (!(dryRunValue instanceof Boolean dryRun)) {
            throw new IllegalArgumentException("dryRun must be a boolean");
        }
        Object targetCodesValue = payload.get("targetCodes");
        if (targetCodesValue == null) {
            return new RetentionRunRequest(dryRun, Set.of());
        }
        if (!(targetCodesValue instanceof Collection<?> values)) {
            throw new IllegalArgumentException("targetCodes must be an array");
        }
        Set<String> targetCodes = new LinkedHashSet<>();
        for (Object value : values) {
            if (!(value instanceof String targetCode) || targetCode.isBlank()) {
                throw new IllegalArgumentException("targetCodes must contain non-blank strings");
            }
            targetCodes.add(targetCode);
        }
        return new RetentionRunRequest(dryRun, targetCodes);
    }

    private static Map<String, Object> safePayload(RetentionRunSummary summary) {
        Map<String, Object> targets = new LinkedHashMap<>();
        summary.targets().forEach((targetCode, target) -> targets.put(targetCode, safeTargetPayload(target)));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("dryRun", summary.dryRun());
        payload.put("startedAt", summary.startedAt().toString());
        payload.put("finishedAt", summary.finishedAt().toString());
        payload.put("tenantCount", summary.tenantCount());
        payload.put("candidateCount", summary.candidateCount());
        payload.put("deletedCount", summary.deletedCount());
        payload.put("heldCount", summary.heldCount());
        payload.put("blockedCount", summary.blockedCount());
        payload.put("failedTargetCount", summary.failedTargetCount());
        payload.put("truncated", summary.truncated());
        payload.put("targets", Map.copyOf(targets));
        return Map.copyOf(payload);
    }

    private static Map<String, Object> safeTargetPayload(RetentionTargetSummary target) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("candidateCount", target.candidateCount());
        payload.put("deletedCount", target.deletedCount());
        payload.put("heldCount", target.heldCount());
        payload.put("blockedCount", target.blockedCount());
        payload.put("failed", target.failed());
        if (target.errorCode() != null) {
            payload.put("errorCode", target.errorCode());
        }
        return Map.copyOf(payload);
    }
}
