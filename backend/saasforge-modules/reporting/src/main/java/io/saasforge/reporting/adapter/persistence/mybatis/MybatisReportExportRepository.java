package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportExportEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportExportMapper;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import org.springframework.dao.DuplicateKeyException;
import java.time.Instant;
import io.saasforge.reporting.domain.business.ReportBusinessReference;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.util.Optional;

public final class MybatisReportExportRepository implements ReportExportRepository {
    private final ReportExportMapper mapper;
    public MybatisReportExportRepository(ReportExportMapper mapper) { this.mapper = mapper; }
    @Override public void insert(ReportExport export) {
        try {
            if (mapper.insert(entity(export)) != 1) conflict();
        } catch (DuplicateKeyException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK,
                    ReportingErrorCode.OPTIMISTIC_LOCK.externalCode(), exception);
        }
    }
    @Override public Optional<ReportExport> findById(Long sourceAppId, Long tenantId, Long exportId) { return Optional.ofNullable(mapper.findById(sourceAppId, tenantId, exportId)).map(MybatisReportExportRepository::domain); }
    @Override
    public Optional<ReportExport> findByIdForUpdate(Long sourceAppId, Long tenantId, Long exportId) {
        return Optional.ofNullable(mapper.findByIdForUpdate(sourceAppId, tenantId, exportId)).map(MybatisReportExportRepository::domain);
    }
    @Override public Optional<ReportExport> findByIdempotencyKey(Long sourceAppId, Long tenantId, Long snapshotId, Long requestedBy, String idempotencyKey) { return Optional.ofNullable(mapper.findByIdempotencyKey(sourceAppId, tenantId, snapshotId, requestedBy, idempotencyKey)).map(MybatisReportExportRepository::domain); }
    @Override public long countActive(Long sourceAppId, Long tenantId) { return mapper.countActive(sourceAppId, tenantId); }
    @Override public long countSubmittedSince(Long sourceAppId, Long tenantId, Instant since) { return mapper.countSubmittedSince(sourceAppId, tenantId, since); }
    @Override public void transition(ReportExport current, ReportExport next) { ReportExportEntity entity = entity(next); entity.setVersionNo(current.versionNo()); if (!current.id().equals(next.id()) || !current.sourceAppId().equals(next.sourceAppId())
            || !current.tenantId().equals(next.tenantId()) || !current.snapshotId().equals(next.snapshotId())
            || !java.util.Objects.equals(current.businessReference(), next.businessReference())
            || !java.util.Objects.equals(current.annotation(), next.annotation())) conflict();
        if (mapper.update(entity, new UpdateWrapper<ReportExportEntity>().eq("id", current.id())
            .eq("source_app_id", current.sourceAppId()).eq("tenant_id", current.tenantId()).eq("status", current.status().name())) != 1) conflict(); }
    private static void conflict() { throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK, ReportingErrorCode.OPTIMISTIC_LOCK.externalCode()); }
    private static ReportExportEntity entity(ReportExport v) { ReportExportEntity e = new ReportExportEntity(); if (v.annotation() != null) { e.setAnnotationText(v.annotation().text()); e.setAnnotationVersion(v.annotation().version()); } if (v.businessReference() != null) { e.setBusinessType(v.businessReference().bizType()); e.setBusinessId(v.businessReference().bizId()); } e.setId(v.id()); e.setSourceAppId(v.sourceAppId()); e.setTenantId(v.tenantId()); e.setSnapshotId(v.snapshotId()); e.setIdempotencyKey(v.idempotencyKey()); e.setFormat(v.format().name()); e.setStatus(v.status().name()); e.setAsyncJobId(v.asyncJobId()); e.setFileCode(v.fileCode()); e.setPayloadDigest(v.payloadDigest()); e.setErrorCode(v.errorCode()); e.setErrorMessage(v.errorMessage()); e.setRequestedBy(v.requestedBy()); e.setCreatedAt(v.createdAt()); e.setStartedAt(v.startedAt()); e.setFinishedAt(v.finishedAt()); e.setUpdatedAt(v.updatedAt()); e.setVersionNo(v.versionNo()); return e; }
    private static ReportExport domain(ReportExportEntity e) { return new ReportExport(e.getId(), e.getSourceAppId(), e.getTenantId(), e.getSnapshotId(), e.getIdempotencyKey(), ReportExportFormat.valueOf(e.getFormat()), ReportExportStatus.valueOf(e.getStatus()), e.getAsyncJobId(), e.getFileCode(), e.getPayloadDigest(), e.getErrorCode(), e.getErrorMessage(), e.getRequestedBy(), e.getCreatedAt(), e.getStartedAt(), e.getFinishedAt(), e.getUpdatedAt(), e.getVersionNo(), e.getBusinessType() == null ? null : new ReportBusinessReference(e.getBusinessType(), e.getBusinessId()), e.getAnnotationText() == null ? null : new io.saasforge.reporting.domain.export.ReportExportAnnotation(e.getAnnotationText(), e.getAnnotationVersion())); }
}
