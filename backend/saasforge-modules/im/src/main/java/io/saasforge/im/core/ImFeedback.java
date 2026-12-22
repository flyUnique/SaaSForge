package io.saasforge.im.core;

import java.time.Instant;

/** One immutable subjective feedback revision for a visible IM answer. */
public record ImFeedback(Long id, Long tenantId, Long sourceAppId, Long conversationId,
                         Long messageId, long revisionNo, Rating rating, Reason reason,
                         Long submittedBy, Long sessionId, String operationKey,
                         String requestDigest, Instant createdAt) {
    public enum Rating { POSITIVE, NEGATIVE }
    public enum Reason { ACCURATE, HELPFUL, INACCURATE, UNHELPFUL, OTHER }
}
