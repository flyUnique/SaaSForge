package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.execution.ReportResultSnapshot;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ReportResultSnapshotRepository {
    void insert(ReportResultSnapshot snapshot);
    Optional<ReportResultSnapshot> findById(Long sourceAppId, Long tenantId, Long id);
    Optional<ReportResultSnapshot> findByExecution(Long sourceAppId, Long tenantId, Long executionId);
    Optional<ReportResultSnapshot> findByExecutionForUpdate(Long sourceAppId, Long tenantId, Long executionId);
    List<ReportResultSnapshot> findRetentionCandidates(Long sourceAppId, Long tenantId, Instant cutoff, Instant cursorAt,
                                                       Long cursorId, int limit);
    int deleteByIds(Long sourceAppId, Long tenantId, List<Long> snapshotIds, Instant cutoff);
    int deleteInlineByExecutionIds(Long sourceAppId, Long tenantId, List<Long> executionIds, Instant cutoff);
}
