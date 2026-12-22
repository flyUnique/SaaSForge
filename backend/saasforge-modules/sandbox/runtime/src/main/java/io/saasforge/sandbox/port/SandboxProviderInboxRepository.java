package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;

public interface SandboxProviderInboxRepository {

    SandboxProviderEventAcceptance bindOrLoad(
            SandboxRuntimeScope scope,
            String providerCode,
            String providerBindingDigest,
            Long sandboxId,
            String capabilityNonceDigest,
            long sequence,
            String providerEventId,
            String canonicalEventDigest,
            Long operationId,
            long fencingToken,
            Instant receivedAt);
}
