package io.saasforge.ai.application;

import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.security.SecurityContext;

import java.time.Instant;

/** Created by the AI owning service after its real invocation claim. */
public final class AiHttpProviderAttempt implements ProviderHttpCredentials.Attempt {
    private final Long sourceAppId;
    private final Long tenantId;
    private final Long invocationId;
    private final int attemptNo;
    private final Instant deadline;
    private final SecurityContext requester;
    private final AiNativeModelRepository.Fact nativeFact;
    private final boolean streaming;
    private final ProviderHttpCredentials.Attempt owner;

    AiHttpProviderAttempt(SecurityContext requester, AiInvocationClaimResult.Claimed claim, boolean streaming) {
        this(requester, claim, streaming, null);
    }

    AiHttpProviderAttempt(SecurityContext requester, AiInvocationClaimResult.Claimed claim, boolean streaming,
            ProviderHttpCredentials.Attempt owner) {
        this(requester.appId(), requester.tenantId(), claim.invocationId(), claim.attemptNo(),
                claim.leaseExpiresAt(), requester, null, streaming, owner);
    }

    AiHttpProviderAttempt(AiNativeModelRepository.Fact fact) {
        this(fact.call().sourceAppId(), fact.call().tenantId(), fact.id(), 1, fact.call().deadline(),
                null, fact, false, null);
    }

    private AiHttpProviderAttempt(Long sourceAppId, Long tenantId, Long invocationId, int attemptNo, Instant deadline,
            SecurityContext requester, AiNativeModelRepository.Fact nativeFact, boolean streaming,
            ProviderHttpCredentials.Attempt owner) {
        this.sourceAppId = sourceAppId;
        this.tenantId = tenantId;
        this.invocationId = invocationId;
        this.attemptNo = attemptNo;
        this.deadline = deadline;
        this.requester = requester;
        this.nativeFact = nativeFact;
        this.streaming = streaming;
        this.owner = owner;
    }

    @Override public Long sourceAppId() { return sourceAppId; }
    @Override public Long tenantId() { return tenantId; }
    @Override public Instant deadline() { return deadline; }
    public Long invocationId() { return invocationId; }
    public int attemptNo() { return attemptNo; }
    public SecurityContext requester() { return requester; }
    public AiNativeModelRepository.Fact nativeFact() { return nativeFact; }
    public ProviderHttpCredentials.Attempt owner() { return owner; }
    public boolean streaming() { return streaming; }
}
