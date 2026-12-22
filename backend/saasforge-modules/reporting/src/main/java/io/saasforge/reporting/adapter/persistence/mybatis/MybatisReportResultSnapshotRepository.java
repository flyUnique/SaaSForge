package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportResultSnapshotMapper;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisReportResultSnapshotRepository implements ReportResultSnapshotRepository {

    private final ReportResultSnapshotMapper mapper;
    private final ReportRuntimePersistenceMapper persistenceMapper;

    public MybatisReportResultSnapshotRepository(ReportResultSnapshotMapper mapper,
                                                 ReportRuntimePersistenceMapper persistenceMapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.persistenceMapper = Objects.requireNonNull(persistenceMapper, "persistenceMapper");
    }

    @Override
    public void insert(ReportResultSnapshot snapshot) {
        try {
            if (mapper.insert(persistenceMapper.toEntity(Objects.requireNonNull(snapshot, "snapshot"))) != 1) conflict();
        } catch (ReportingRuntimeException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT", exception);
        }
    }

    @Override
    public Optional<ReportResultSnapshot> findById(Long sourceAppId, Long tenantId, Long id) {
        return Optional.ofNullable(mapper.findById(requiredId(sourceAppId, "sourceAppId"), requiredId(tenantId, "tenantId"),
                requiredId(id, "id"))).map(persistenceMapper::toSnapshot);
    }

    @Override
    public Optional<ReportResultSnapshot> findByExecution(Long sourceAppId, Long tenantId, Long executionId) {
        return Optional.ofNullable(mapper.findByExecution(requiredId(sourceAppId, "sourceAppId"),
                requiredId(tenantId, "tenantId"), requiredId(executionId, "executionId"))).map(persistenceMapper::toSnapshot);
    }

    @Override
    public Optional<ReportResultSnapshot> findByExecutionForUpdate(Long sourceAppId, Long tenantId, Long executionId) {
        return Optional.ofNullable(mapper.findByExecutionForUpdate(requiredId(sourceAppId, "sourceAppId"),
                requiredId(tenantId, "tenantId"), requiredId(executionId, "executionId"))).map(persistenceMapper::toSnapshot);
    }

    @Override
    public List<ReportResultSnapshot> findRetentionCandidates(Long sourceAppId, Long tenantId, Instant cutoff, Instant cursorAt,
                                                               Long cursorId, int limit) {
        validateCursor(sourceAppId, tenantId, cutoff, cursorAt, cursorId, limit);
        return mapper.findRetentionCandidates(sourceAppId, tenantId, cutoff, cursorAt, cursorId, limit).stream()
                .map(persistenceMapper::toSnapshot).toList();
    }

    @Override
    public int deleteByIds(Long sourceAppId, Long tenantId, List<Long> snapshotIds, Instant cutoff) {
        Long appId = requiredId(sourceAppId, "sourceAppId");
        Long normalizedTenantId = requiredId(tenantId, "tenantId");
        Objects.requireNonNull(cutoff, "cutoff");
        List<Long> ids = requiredIds(snapshotIds, "snapshotIds");
        return ids.isEmpty() ? 0 : mapper.deleteByIds(appId, normalizedTenantId, ids, cutoff);
    }

    @Override
    public int deleteInlineByExecutionIds(Long sourceAppId, Long tenantId, List<Long> executionIds, Instant cutoff) {
        Long appId = requiredId(sourceAppId, "sourceAppId");
        Long normalizedTenantId = requiredId(tenantId, "tenantId");
        Objects.requireNonNull(cutoff, "cutoff");
        List<Long> ids = requiredIds(executionIds, "executionIds");
        return ids.isEmpty() ? 0 : mapper.deleteInlineByExecutionIds(appId, normalizedTenantId, ids, cutoff);
    }

    private static void validateCursor(Long sourceAppId, Long tenantId, Instant cutoff, Instant cursorAt, Long cursorId, int limit) {
        requiredId(sourceAppId, "sourceAppId");
        requiredId(tenantId, "tenantId");
        Objects.requireNonNull(cutoff, "cutoff");
        if ((cursorAt == null) != (cursorId == null)) throw new IllegalArgumentException("retention cursor is incomplete");
        if (cursorId != null) requiredId(cursorId, "cursorId");
        if (limit < 1 || limit > 1000) throw new IllegalArgumentException("invalid retention limit");
    }

    private static List<Long> requiredIds(List<Long> values, String name) {
        Objects.requireNonNull(values, name);
        values.forEach(value -> requiredId(value, name));
        return List.copyOf(values);
    }

    private static Long requiredId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    private static void conflict() {
        throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
    }
}
