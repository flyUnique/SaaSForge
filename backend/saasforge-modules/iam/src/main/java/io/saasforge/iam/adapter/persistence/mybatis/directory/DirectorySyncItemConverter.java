package io.saasforge.iam.adapter.persistence.mybatis.directory;
import io.saasforge.iam.core.directory.DirectorySyncItem;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectoryImportResult;
public final class DirectorySyncItemConverter {
    public DirectorySyncItemEntity toEntity(DirectorySyncItem item) {
        var row = new DirectorySyncItemEntity();
        row.setId(item.itemId());
        row.setRunId(item.runId());
        row.setSourceAppId(item.sourceAppId());
        row.setTenantId(item.tenantId());
        row.setSourceCode(item.sourceKey().sourceCode());
        row.setEnterpriseNamespace(item.sourceKey().enterpriseNamespace());
        row.setAttempt(item.attempt());
        row.setPageNo(item.pageNo());
        row.setItemPosition(item.itemPosition());
        row.setExternalUserUuid(item.externalUuid());
        row.setExternalIdentityId(item.externalIdentityId());
        row.setUserId(item.userId());
        row.setOutcome(item.outcome().name());
        row.setErrorCode(item.errorCode());
        row.setActorType("SYSTEM");
        row.setActorId(null);
        row.setExecutionReference(item.executionReference());
        row.setOccurredAt(item.occurredAt());
        return row;
    }
    public DirectorySyncItem toDomain(DirectorySyncItemEntity row) {
        return new DirectorySyncItem(row.getId(), row.getRunId(), row.getSourceAppId(), row.getTenantId(),
                new DirectorySourceKey(row.getSourceCode(), row.getEnterpriseNamespace()), row.getAttempt(), row.getPageNo(),
                row.getItemPosition(), row.getExternalUserUuid(), row.getExternalIdentityId(), row.getUserId(),
                DirectoryImportResult.Outcome.valueOf(row.getOutcome()), row.getErrorCode(), row.getExecutionReference(), row.getOccurredAt());
    }
}
