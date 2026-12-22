package io.saasforge.iam.adapter.persistence.mybatis.directory;
import io.saasforge.iam.core.directory.DirectorySyncRun;
import io.saasforge.iam.core.directory.DirectorySyncRunStatus;
import io.saasforge.iam.core.directory.DirectorySyncCounts;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.PrincipalType;

public final class DirectorySyncRunConverter {
    public DirectorySyncRunEntity toEntity(DirectorySyncRun run) {
        var row = new DirectorySyncRunEntity();
        row.setId(run.runId());
        row.setSourceCode(run.sourceKey().sourceCode());
        row.setEnterpriseNamespace(run.sourceKey().enterpriseNamespace());
        row.setSourceAppId(run.sourceAppId());
        row.setTenantId(run.tenantId());
        row.setRequestKey(run.requestKey());
        row.setJobId(run.jobId());
        row.setRequestedByType(run.requestedBy().type().name());
        row.setRequestedById(run.requestedBy().id());
        row.setRequestedExecutionReference(run.requestedBy().executionReference());
        row.setRequestedAt(run.requestedAt());
        row.setExecutionReference(run.executionReference());
        row.setStatus(run.status().name());
        row.setAttempt(run.attempt());
        row.setSourceTotal(run.sourceTotal());
        row.setScanComplete(run.scanComplete());
        row.setProcessedCount(run.counts().processed());
        row.setCreatedCount(run.counts().created());
        row.setUpdatedCount(run.counts().updated());
        row.setUnchangedCount(run.counts().unchanged());
        row.setDepartedCount(run.counts().departed());
        row.setConflictCount(run.counts().conflict());
        row.setFailedCount(run.counts().failed());
        row.setStartedAt(run.startedAt());
        row.setCompletedAt(run.completedAt());
        row.setLeaseExpiresAt(run.leaseExpiresAt());
        row.setFenceNo(run.fenceNo());
        row.setLastErrorCode(run.lastErrorCode());
        row.setVersionNo(run.versionNo());
        return row;
    }
    public DirectorySyncRun toDomain(DirectorySyncRunEntity row) {
        return new DirectorySyncRun(row.getId(), new DirectorySourceKey(row.getSourceCode(), row.getEnterpriseNamespace()),
                row.getSourceAppId(), row.getTenantId(), row.getRequestKey(), row.getJobId(),
                new MetadataMaintenanceActor(PrincipalType.valueOf(row.getRequestedByType()), row.getRequestedById(), row.getRequestedExecutionReference()),
                row.getRequestedAt(), row.getExecutionReference(), DirectorySyncRunStatus.valueOf(row.getStatus()), row.getAttempt(),
                row.getSourceTotal(), row.getScanComplete(), new DirectorySyncCounts(row.getCreatedCount(), row.getUpdatedCount(),
                row.getUnchangedCount(), row.getDepartedCount(), row.getConflictCount(), row.getFailedCount()),
                row.getStartedAt(), row.getCompletedAt(), row.getLeaseExpiresAt(), row.getFenceNo(), row.getLastErrorCode(), row.getVersionNo());
    }
}
