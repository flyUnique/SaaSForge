package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.export.ReportExport;

import java.time.Instant;
import java.util.Optional;

public interface ReportExportRepository {
    void insert(ReportExport export);
    Optional<ReportExport> findById(Long sourceAppId, Long tenantId, Long exportId);
    Optional<ReportExport> findByIdForUpdate(Long sourceAppId, Long tenantId, Long exportId);
    Optional<ReportExport> findByIdempotencyKey(Long sourceAppId, Long tenantId, Long snapshotId, Long requestedBy,
                                                 String idempotencyKey);
    long countActive(Long sourceAppId, Long tenantId);
    long countSubmittedSince(Long sourceAppId, Long tenantId, Instant since);
    void transition(ReportExport current, ReportExport next);
}
