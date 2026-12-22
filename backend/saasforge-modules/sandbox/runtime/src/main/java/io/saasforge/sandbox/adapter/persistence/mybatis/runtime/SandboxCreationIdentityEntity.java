package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import java.time.Instant;

public final class SandboxCreationIdentityEntity {
    public Long tenantId;
    public Long sourceAppId;
    public String idempotencyKey;
    public String requestDigest;
    public Long sandboxId;
    public String requestedByType;
    public Long requestedById;
    public String executionReference;
    public Instant requestedAt;
}
