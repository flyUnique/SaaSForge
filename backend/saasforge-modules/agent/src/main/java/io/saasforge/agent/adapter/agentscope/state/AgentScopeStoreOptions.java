package io.saasforge.agent.adapter.agentscope.state;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

public record AgentScopeStoreOptions(
        Clock clock,
        Supplier<Long> ids,
        Instant expiresAt,
        int maxEntryBytes,
        long maxSessionBytes,
        int maxEntries) {
    public AgentScopeStoreOptions {
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(ids, "ids");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (maxEntryBytes <= 0
                || maxSessionBytes < maxEntryBytes
                || maxEntries <= 0
                || maxEntries > 10000)
            throw new IllegalArgumentException("AGENT_SCOPE_STORE_LIMIT_INVALID");
    }
}
