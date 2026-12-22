package io.saasforge.im.core;

import java.time.Instant;

public record ImBindingHistory(Long id, Long tenantId, Long sourceAppId, Long bindingId,
                               String action, Long actorId, Instant occurredAt) { }
