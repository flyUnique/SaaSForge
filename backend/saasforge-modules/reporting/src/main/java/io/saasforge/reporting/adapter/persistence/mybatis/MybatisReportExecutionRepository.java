package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportExecutionEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportExecutionMapper;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.domain.execution.ReportExecution;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisReportExecutionRepository implements ReportExecutionRepository {

    private final ReportExecutionMapper mapper;
    private final ReportRuntimePersistenceMapper persistenceMapper;

    public MybatisReportExecutionRepository(ReportExecutionMapper mapper, ReportRuntimePersistenceMapper persistenceMapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.persistenceMapper = Objects.requireNonNull(persistenceMapper, "persistenceMapper");
    }

    @Override
    public void insert(ReportExecution execution) {
        try {
            if (mapper.insert(persistenceMapper.toEntity(Objects.requireNonNull(execution, "execution"))) != 1) conflict();
        } catch (ReportingRuntimeException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT", exception);
        }
    }

    @Override
    public Optional<ReportExecution> findById(Long sourceAppId, Long tenantId, Long id) {
        return Optional.ofNullable(mapper.findById(requiredId(sourceAppId, "sourceAppId"), requiredId(tenantId, "tenantId"),
                requiredId(id, "id"))).map(persistenceMapper::toExecution);
    }

    @Override
    public Optional<ReportExecution> findRetentionCandidateForUpdate(Long sourceAppId, Long tenantId, Long id, Instant cutoff) {
        return Optional.ofNullable(mapper.findRetentionCandidateForUpdate(requiredId(sourceAppId, "sourceAppId"),
                requiredId(tenantId, "tenantId"), requiredId(id, "id"), Objects.requireNonNull(cutoff, "cutoff")))
                .map(persistenceMapper::toExecution);
    }

    @Override
    public Optional<ReportExecution> findByIdForUpdate(Long sourceAppId, Long tenantId, Long id) {
        return Optional.ofNullable(mapper.findByIdForUpdate(requiredId(sourceAppId, "sourceAppId"), requiredId(tenantId, "tenantId"),
                requiredId(id, "id"))).map(persistenceMapper::toExecution);
    }

    @Override
    public Optional<ReportExecution> findByIdempotency(Long sourceAppId, Long tenantId, Long reportVersionId,
                                                        String idempotencyKey) {
        return Optional.ofNullable(mapper.findByIdempotency(requiredId(sourceAppId, "sourceAppId"), requiredId(tenantId, "tenantId"),
                requiredId(reportVersionId, "reportVersionId"), requiredText(idempotencyKey, "idempotencyKey")))
                .map(persistenceMapper::toExecution);
    }

    @Override
    public void lockTenantSubmission(Long sourceAppId, Long tenantId) {
        Long appId = requiredId(sourceAppId, "sourceAppId");
        Long normalizedTenantId = requiredId(tenantId, "tenantId");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("tenant submission lock requires an active transaction");
        }
        mapper.lockTenantSubmission(advisoryKey(appId, normalizedTenantId));
    }

    @Override
    public long countActive(Long sourceAppId, Long tenantId) {
        return mapper.countActive(requiredId(sourceAppId, "sourceAppId"), requiredId(tenantId, "tenantId"));
    }

    @Override
    public long countSubmittedSince(Long sourceAppId, Long tenantId, Instant since) {
        return mapper.countSubmittedSince(requiredId(sourceAppId, "sourceAppId"),
                requiredId(tenantId, "tenantId"), Objects.requireNonNull(since, "since"));
    }

    @Override
    public void transition(ReportExecution current, ReportExecution next) {
        ReportExecution expected = Objects.requireNonNull(current, "current");
        ReportExecution target = Objects.requireNonNull(next, "next");
        if (!expected.id().equals(target.id()) || !expected.sourceAppId().equals(target.sourceAppId())
                || !expected.tenantId().equals(target.tenantId())) {
            throw new IllegalArgumentException("execution transition identity must not change");
        }
        if (mapper.transition(persistenceMapper.toEntity(target), expected.status().name(), expected.versionNo()) != 1) {
            transitionConflict(expected);
        }
    }

    @Override
    public List<ReportExecution> findRetentionCandidates(Long sourceAppId, Long tenantId, Instant cutoff, Instant cursorAt,
                                                          Long cursorId, int limit) {
        validateCursor(sourceAppId, tenantId, cutoff, cursorAt, cursorId, limit);
        return mapper.findRetentionCandidates(sourceAppId, tenantId, cutoff, cursorAt, cursorId, limit).stream()
                .map(persistenceMapper::toExecution).toList();
    }

    @Override
    public int deleteTerminalWithoutSnapshot(Long sourceAppId, Long tenantId, List<Long> executionIds, Instant cutoff) {
        Long appId = requiredId(sourceAppId, "sourceAppId");
        Long normalizedTenantId = requiredId(tenantId, "tenantId");
        Objects.requireNonNull(cutoff, "cutoff");
        List<Long> ids = requiredIds(executionIds, "executionIds");
        return ids.isEmpty() ? 0 : mapper.deleteTerminalWithoutSnapshot(appId, normalizedTenantId, ids, cutoff);
    }

    private void transitionConflict(ReportExecution expected) {
        ReportExecutionEntity persisted = mapper.findById(expected.sourceAppId(), expected.tenantId(), expected.id());
        if (persisted == null) {
            throw new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
        }
        if (!expected.status().name().equals(persisted.getStatus())) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
        }
        if (persisted.getVersionNo() != expected.versionNo()) {
            throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK, "REPORT_OPTIMISTIC_LOCK");
        }
        conflict();
    }

    private static long advisoryKey(Long sourceAppId, Long tenantId) {
        byte[] input = (sourceAppId + ":" + tenantId).getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.wrap(Sha256Digests.rawBytes(input)).getLong();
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

    private static String requiredText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    private static void conflict() {
        throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
    }
}
