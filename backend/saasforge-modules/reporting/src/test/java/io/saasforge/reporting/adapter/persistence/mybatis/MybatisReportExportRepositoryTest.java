package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportExportEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportExportMapper;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.reporting.domain.export.ReportExportStatus;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisReportExportRepositoryTest {

    @Test
    void translatesConcurrentUniqueConflictToStableOptimisticLockError() {
        ReportExportMapper mapper = mock(ReportExportMapper.class);
        when(mapper.insert(any(ReportExportEntity.class)))
                .thenThrow(new DuplicateKeyException("duplicate export"));

        assertThatThrownBy(() -> new MybatisReportExportRepository(mapper).insert(domain()))
                .isInstanceOfSatisfying(ReportingRuntimeException.class,
                        exception -> assertThat(exception.getErrorCode())
                                .isEqualTo(ReportingErrorCode.OPTIMISTIC_LOCK));
    }

    @Test
    void findsExportByScopedIdempotencyKey() {
        ReportExportMapper mapper = mock(ReportExportMapper.class);
        ReportExportEntity entity = entity();
        when(mapper.findByIdempotencyKey(1L, 10L, 401L, 9L, "request-1")).thenReturn(entity);

        ReportExport export = new MybatisReportExportRepository(mapper)
                .findByIdempotencyKey(1L, 10L, 401L, 9L, "request-1").orElseThrow();

        assertThat(export.id()).isEqualTo(900L);
        assertThat(export.idempotencyKey()).isEqualTo("request-1");
        verify(mapper).findByIdempotencyKey(1L, 10L, 401L, 9L, "request-1");
    }

    private static ReportExportEntity entity() {
        ReportExport export = domain();
        ReportExportEntity entity = new ReportExportEntity();
        entity.setId(export.id());
        entity.setSourceAppId(export.sourceAppId());
        entity.setTenantId(export.tenantId());
        entity.setSnapshotId(export.snapshotId());
        entity.setIdempotencyKey(export.idempotencyKey());
        entity.setFormat(export.format().name());
        entity.setStatus(export.status().name());
        entity.setAsyncJobId(export.asyncJobId());
        entity.setRequestedBy(export.requestedBy());
        entity.setCreatedAt(export.createdAt());
        entity.setUpdatedAt(export.updatedAt());
        entity.setVersionNo(export.versionNo());
        return entity;
    }

    private static ReportExport domain() {
        return ReportExport.queued(900L, 1L, 10L, 401L, "request-1", ReportExportFormat.XLSX,
                700L, 9L, Instant.parse("2026-08-22T08:00:00Z"));
    }
}
