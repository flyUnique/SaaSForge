package io.saasforge.dataexchange.adapter.retention;

import io.saasforge.asynctask.port.AsyncJobDeletionListener;
import io.saasforge.dataexchange.adapter.file.DataExchangeFileReferences;
import io.saasforge.dataexchange.application.export.ExportAcceptance;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.security.ExecutionScope;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** The acceptance survives any outstanding managed File write or physical deletion. */
public final class DataExchangeExportAcceptanceRetention implements AsyncJobDeletionListener {
    private final ExportAcceptanceRepository acceptances;
    private final Supplier<StorageWriteRepository> writes;

    public DataExchangeExportAcceptanceRetention(ExportAcceptanceRepository acceptances, Supplier<StorageWriteRepository> writes) {
        this.acceptances = Objects.requireNonNull(acceptances);
        this.writes = Objects.requireNonNull(writes);
    }

    public boolean canDelete(Long tenantId, Long sourceAppId, Long jobId) {
        return acceptances.findByJobIds(tenantId, sourceAppId, List.of(jobId)).stream().noneMatch(this::hasOutstandingFile);
    }

    @Override
    public void beforeDelete(ExecutionScope scope, Long tenantId, Long sourceAppId, List<Long> jobIds) {
        if (scope != ExecutionScope.APP) return;
        for (var acceptance : acceptances.findByJobIds(tenantId, sourceAppId, jobIds)) {
            if (hasOutstandingFile(acceptance)) {
                throw DataExchangeJobException.permanent(ErrorType.CONFLICT, "EXCHANGE_EXPORT_FILE_RETAINED",
                        "Export File storage must be reconciled before deleting its Job");
            }
            acceptances.delete(tenantId, sourceAppId, acceptance.jobId());
        }
    }

    private boolean hasOutstandingFile(ExportAcceptance acceptance) {
        var repository = writes.get();
        return repository != null && repository.hasOutstandingBusinessWrite(acceptance.tenantId(), acceptance.sourceAppId(),
                DataExchangeFileReferences.ASYNC_JOB_BIZ_TYPE, acceptance.jobId().toString(), ExchangeFileRole.EXPORT_RESULT.name());
    }
}
