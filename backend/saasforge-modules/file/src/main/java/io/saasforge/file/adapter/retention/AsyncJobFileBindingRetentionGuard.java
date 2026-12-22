package io.saasforge.file.adapter.retention;

import io.saasforge.file.adapter.persistence.mybatis.FileBindingMapper;
import io.saasforge.retention.port.RetentionReferenceGuard;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public final class AsyncJobFileBindingRetentionGuard implements RetentionReferenceGuard {

    private final FileBindingMapper mapper;

    public AsyncJobFileBindingRetentionGuard(FileBindingMapper mapper) {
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
        return Set.copyOf(new LinkedHashSet<>(mapper.findActiveAsyncJobIds(tenantId, resourceIds)));
    }
}
