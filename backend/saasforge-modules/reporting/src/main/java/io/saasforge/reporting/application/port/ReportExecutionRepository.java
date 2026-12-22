package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.execution.ReportExecution;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ReportExecutionRepository {
    void insert(ReportExecution execution);
    Optional<ReportExecution> findById(Long sourceAppId, Long tenantId, Long id);
    Optional<ReportExecution> findRetentionCandidateForUpdate(Long sourceAppId, Long tenantId, Long id, Instant cutoff);
    Optional<ReportExecution> findByIdForUpdate(Long sourceAppId, Long tenantId, Long id);
    Optional<ReportExecution> findByIdempotency(Long sourceAppId, Long tenantId, Long reportVersionId, String idempotencyKey);
    void lockTenantSubmission(Long sourceAppId, Long tenantId);
    long countActive(Long sourceAppId, Long tenantId);
    long countSubmittedSince(Long sourceAppId, Long tenantId, Instant since);
    void transition(ReportExecution current, ReportExecution next);
    List<ReportExecution> findRetentionCandidates(Long sourceAppId, Long tenantId, Instant cutoff, Instant cursorAt,
                                                   Long cursorId, int limit);
    int deleteTerminalWithoutSnapshot(Long sourceAppId, Long tenantId, List<Long> executionIds, Instant cutoff);
}
