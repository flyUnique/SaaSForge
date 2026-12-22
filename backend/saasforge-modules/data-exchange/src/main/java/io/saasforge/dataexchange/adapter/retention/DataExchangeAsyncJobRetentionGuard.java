package io.saasforge.dataexchange.adapter.retention;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.application.job.DataExchangeJobQueryService;
import io.saasforge.retention.port.RetentionReferenceGuard;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public final class DataExchangeAsyncJobRetentionGuard implements RetentionReferenceGuard {

    private final AsyncJobRepository jobs;

    public DataExchangeAsyncJobRetentionGuard(AsyncJobRepository jobs) {
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
    }

    @Override
    public String targetCode() {
        return "async-job";
    }

    @Override
    public boolean supports(String candidateTargetCode) {
        return "async-job".equals(candidateTargetCode) || "async-job-failed".equals(candidateTargetCode);
    }

    @Override
    public Set<Long> blockedResourceIds(Long tenantId, Set<Long> resourceIds, Instant now) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(resourceIds, "resourceIds must not be null");
        if (resourceIds.isEmpty()) {
            return Set.of();
        }
        Set<Long> blocked = jobs.findByIds(tenantId, resourceIds).stream()
                .filter(job -> DataExchangeJobQueryService.isDataExchangeJobType(job.jobType()))
                .map(job -> job.jobId())
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        return Set.copyOf(blocked);
    }
}
