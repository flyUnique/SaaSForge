package io.saasforge.dataexchange.application.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.dataexchange.application.export.ExportAcceptance;
import io.saasforge.security.ExecutionScope;

import java.util.List;

public interface ExportAcceptanceRepository {
    void insert(ExportAcceptance acceptance);

    List<ExportAcceptance> findByJobIds(Long tenantId, Long sourceAppId, List<Long> jobIds);

    /** Used by the owned terminal deletion listener under the existing Job lock. */
    void delete(Long tenantId, Long sourceAppId, Long jobId);

    default boolean matches(AsyncJob job) {
        return job.executionScope() == ExecutionScope.APP
                && findByJobIds(job.tenantId(), job.sourceAppId(), List.of(job.jobId())).stream()
                        .anyMatch(acceptance -> acceptance.matches(job));
    }
}
