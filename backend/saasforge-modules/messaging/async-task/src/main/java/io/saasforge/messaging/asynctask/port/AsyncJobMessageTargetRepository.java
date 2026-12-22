package io.saasforge.messaging.asynctask.port;

import io.saasforge.messaging.asynctask.core.AsyncJobMessageTarget;
import io.saasforge.security.ExecutionScope;
import io.saasforge.messaging.core.MessageEnvelope;
import java.util.Optional;

public interface AsyncJobMessageTargetRepository {
    Optional<AsyncJobMessageTarget> find(ExecutionScope scope,Long tenantId,Long sourceAppId,Long jobId);
    void insert(AsyncJobMessageTarget target);
    boolean hasDispatchedFrame(MessageEnvelope envelope);
}
