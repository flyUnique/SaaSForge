package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;

import java.util.Objects;

public record SandboxProviderEffectState(
        SandboxProviderEffectPhase phase,
        String providerReferenceDigest,
        long version
) {

    public SandboxProviderEffectState {
        Objects.requireNonNull(phase, "phase must not be null");
        if (providerReferenceDigest != null
                && !providerReferenceDigest.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException("providerReferenceDigest must be a sha256 digest");
        }
        if (version < 0) {
            throw new IllegalArgumentException("version must be non-negative");
        }
    }

    public static SandboxProviderEffectState initial() {
        return new SandboxProviderEffectState(SandboxProviderEffectPhase.NOT_STARTED, null, 0L);
    }

    public SandboxProviderEffectState advance(
            SandboxProviderEffectPhase nextPhase,
            String nextProviderReferenceDigest
    ) {
        Objects.requireNonNull(nextPhase, "nextPhase must not be null");
        if (!phase.canAdvanceTo(nextPhase)) {
            throw new IllegalStateException("invalid provider effect transition: " + phase + " -> " + nextPhase);
        }
        String nextDigest = nextPhase == SandboxProviderEffectPhase.RECONCILING
                ? providerReferenceDigest
                : nextProviderReferenceDigest;
        if (nextPhase != SandboxProviderEffectPhase.RECONCILING && nextDigest == null) {
            throw new IllegalArgumentException("providerReferenceDigest is required after an effect starts");
        }
        return new SandboxProviderEffectState(nextPhase, nextDigest, version + 1);
    }
}
