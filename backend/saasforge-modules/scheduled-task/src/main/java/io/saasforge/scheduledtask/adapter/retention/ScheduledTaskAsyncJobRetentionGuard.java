package io.saasforge.scheduledtask.adapter.retention;

import io.saasforge.retention.port.RetentionReferenceGuard;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordMapper;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public final class ScheduledTaskAsyncJobRetentionGuard implements RetentionReferenceGuard {

    private final ScheduledTaskTriggerRecordMapper mapper;

    public ScheduledTaskAsyncJobRetentionGuard(ScheduledTaskTriggerRecordMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public String targetCode() {
        return "async-job";
    }

    @Override
    public boolean supports(String candidateTargetCode) {
        return Set.of("async-job", "async-job-failed", "async-job-platform", "async-job-failed-platform")
                .contains(candidateTargetCode);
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
