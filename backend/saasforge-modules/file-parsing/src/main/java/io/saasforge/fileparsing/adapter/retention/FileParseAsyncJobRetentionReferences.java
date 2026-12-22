package io.saasforge.fileparsing.adapter.retention;

import io.saasforge.asynctask.port.AsyncJobDeletionListener;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseSubmissionItemMapper;
import io.saasforge.retention.port.RetentionReferenceGuard;
import io.saasforge.security.ExecutionScope;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Preserves accepted submission evidence and detaches nullable technical references on job cleanup. */
public final class FileParseAsyncJobRetentionReferences implements RetentionReferenceGuard, AsyncJobDeletionListener {
    private final FileParseSubmissionItemMapper mapper;

    public FileParseAsyncJobRetentionReferences(FileParseSubmissionItemMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public String targetCode() {
        return "async-job";
    }

    @Override
    public boolean supports(String candidateTargetCode) {
        return "async-job".equals(candidateTargetCode) || "async-job-failed".equals(candidateTargetCode);
    }

    @Override
    public Set<Long> blockedResourceIds(Long tenantId, Set<Long> resourceIds, Instant now) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(resourceIds, "resourceIds must not be null");
        if (resourceIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(mapper.findAcceptedAsyncJobIds(tenantId, resourceIds));
    }

    @Override
    public void beforeDelete(ExecutionScope executionScope, Long tenantId, Long sourceAppId, List<Long> jobIds) {
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        List<Long> ids = List.copyOf(Objects.requireNonNull(jobIds, "jobIds must not be null"));
        if (executionScope != ExecutionScope.APP || ids.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("file parse reference cleanup requires an active transaction");
        }
        var references = mapper.lockAsyncJobReferenceStatuses(tenantId, sourceAppId, ids);
        if (references.contains("ACCEPTED")) {
            throw new IllegalStateException("accepted file parse submissions retain their async jobs");
        }
        mapper.detachAsyncJobs(tenantId, sourceAppId, ids);
    }
}
