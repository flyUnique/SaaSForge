package io.saasforge.ai.adapter.retention;

import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationMapper;
import io.saasforge.retention.port.RetentionReferenceGuard;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public final class AiAsyncJobRetentionGuard implements RetentionReferenceGuard {

    private final AiInvocationMapper mapper;

    public AiAsyncJobRetentionGuard(AiInvocationMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override public String targetCode() { return "async-job"; }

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
        return Set.copyOf(new LinkedHashSet<>(mapper.findReferencedAsyncJobIds(tenantId, resourceIds)));
    }
}
