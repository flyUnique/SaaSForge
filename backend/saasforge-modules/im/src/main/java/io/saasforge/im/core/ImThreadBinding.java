package io.saasforge.im.core;

import java.time.Instant;

public record ImThreadBinding(
        Long id,
        Long tenantId,
        Long sourceAppId,
        Long conversationId,
        Long principalId,
        Long threadId,
        Long boundBy,
        Instant boundAt) {
}
