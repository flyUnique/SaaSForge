package io.saasforge.messaging.asynctask.core;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.messaging.core.MessageTargetReference;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.ExecutionScope;
import java.time.Instant;
import java.util.Objects;

/** Immutable technical acceptance fact; requester and executor remain owned by the task. */
public record AsyncJobMessageTarget(Long id,ExecutionScope executionScope,Long tenantId,Long sourceAppId,Long jobId,
        MessageTargetReference target,String traceId,Instant acceptedAt) {
    public AsyncJobMessageTarget {
        id=MessagingConfigValues.id(id);jobId=MessagingConfigValues.id(jobId);
        Objects.requireNonNull(executionScope).validate(tenantId,sourceAppId);Objects.requireNonNull(target);Objects.requireNonNull(acceptedAt);
        if ((target.bindingOwner().scope()==MetadataScope.APP && !target.bindingOwner().appId().equals(sourceAppId))
                || (executionScope==ExecutionScope.PLATFORM && target.bindingOwner().scope()!=MetadataScope.GLOBAL)) {
            throw new IllegalArgumentException("task target owner does not match execution scope");
        }
    }
    public void requireJob(AsyncJob job) {
        if (!jobId.equals(job.jobId()) || executionScope!=job.executionScope() || !tenantId.equals(job.tenantId()) || !Objects.equals(sourceAppId,job.sourceAppId())) {
            throw new IllegalArgumentException("MQ_TASK_TARGET_SCOPE_MISMATCH");
        }
    }
}
