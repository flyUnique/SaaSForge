package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.application.export.ExportAcceptance;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.security.ExecutionScope;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Objects;

public final class MybatisExportAcceptanceRepository implements ExportAcceptanceRepository {
    private final ExportAcceptanceMapper mapper;

    public MybatisExportAcceptanceRepository(ExportAcceptanceMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    public void insert(ExportAcceptance acceptance) {
        requireTransaction();
        if (mapper.insert(acceptance) != 1) throw new IllegalStateException("Export acceptance was not saved");
    }

    @Override
    public List<ExportAcceptance> findByJobIds(Long tenantId, Long sourceAppId, List<Long> jobIds) {
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        return jobIds.isEmpty() ? List.of() : mapper.findByJobIds(tenantId, sourceAppId, jobIds);
    }

    @Override
    public void delete(Long tenantId, Long sourceAppId, Long jobId) {
        requireTransaction();
        ExecutionScope.APP.validate(tenantId, sourceAppId);
        if (mapper.delete(tenantId, sourceAppId, jobId) != 1) throw new IllegalStateException("Export acceptance changed");
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Export acceptance requires the owning Job transaction");
        }
    }
}
