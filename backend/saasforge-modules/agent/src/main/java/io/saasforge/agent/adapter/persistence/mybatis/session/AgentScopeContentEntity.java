package io.saasforge.agent.adapter.persistence.mybatis.session;

import io.saasforge.agent.core.payload.AgentStoredPayload;

import java.time.Instant;

public final class AgentScopeContentEntity {
    public Long id;
    public String path;
    public long revision;
    public long fence;
    public String sdkVersion;
    public int codecVersion;
    public String payload;
    public String digest;
    public Instant expiresAt;
    public Instant redactedAt;
    public boolean deleted;

    public AgentStoredPayload payload() {
        return redactedAt == null
                ? new AgentStoredPayload(payload, digest)
                : AgentStoredPayload.redacted(digest, redactedAt);
    }
}
