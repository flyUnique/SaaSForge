package io.saasforge.sandbox.provider;

import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;

public interface SandboxProviderEffectRecorder {

    SandboxProviderEffectState current();

    SandboxProviderEffectState advance(
            long expectedVersion,
            SandboxProviderEffectPhase nextPhase,
            String providerReferenceDigest
    );
}
