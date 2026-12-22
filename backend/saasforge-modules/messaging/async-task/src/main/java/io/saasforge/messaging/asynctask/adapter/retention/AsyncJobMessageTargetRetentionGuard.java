package io.saasforge.messaging.asynctask.adapter.retention;

import io.saasforge.messaging.asynctask.adapter.persistence.mybatis.AsyncJobMessageTargetMapper;
import io.saasforge.retention.port.RetentionReferenceGuard;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Trigger and receipt evidence stays with its parent pin; unsettled triggers retain their task. */
public final class AsyncJobMessageTargetRetentionGuard implements RetentionReferenceGuard {
    public enum Kind { JOB,OUTBOX,CONSUMPTION }
    private final AsyncJobMessageTargetMapper mapper;
    private final Kind kind;
    public AsyncJobMessageTargetRetentionGuard(AsyncJobMessageTargetMapper mapper,Kind kind) { this.mapper=Objects.requireNonNull(mapper);this.kind=Objects.requireNonNull(kind); }
    @Override public String targetCode() { return switch(kind) { case JOB -> "async-job";case OUTBOX -> "messaging-outbox";case CONSUMPTION -> "messaging-consume"; }; }
    @Override public boolean supports(String code) {
        String base=targetCode();return base.equals(code)||(base+"-failed").equals(code)||(base+"-platform").equals(code)||(base+"-failed-platform").equals(code);
    }
    @Override public Set<Long> blockedResourceIds(Long tenantId,Set<Long> resourceIds,Instant now) {
        Objects.requireNonNull(tenantId);var ids=List.copyOf(resourceIds);if (ids.isEmpty()) return Set.of();
        return Set.copyOf(switch(kind) { case JOB -> mapper.blockedMaintenanceJobs(tenantId,ids);case OUTBOX -> mapper.retainedOutbox(tenantId,ids);case CONSUMPTION -> mapper.retainedConsumption(tenantId,ids); });
    }
}
