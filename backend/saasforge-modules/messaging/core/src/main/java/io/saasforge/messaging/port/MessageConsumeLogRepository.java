package io.saasforge.messaging.port;

import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageReceiveContext;
import io.saasforge.messaging.core.MessageConsumeStartResult;

import java.time.Instant;

public interface MessageConsumeLogRepository {

    /** Read-only check of the original immutable receipt. No processing claim or lock is taken. */
    default boolean hasSucceeded(MessageEnvelope envelope, MessageReceiveContext source) { return false; }

    MessageConsumeStartResult tryStart(MessageEnvelope envelope, MessageReceiveContext source);

    boolean markSucceeded(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long connectionId, String consumerCode, String messageId, long expectedVersionNo, Instant now);

    boolean markFailed(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, Long connectionId, String consumerCode, String messageId, long expectedVersionNo, String lastError, Instant now);
}
