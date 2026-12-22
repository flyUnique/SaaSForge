package io.saasforge.sandbox.cloudfunction;

import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.provider.SandboxProviderEffectRecorder;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;

final class TestSandboxProviderEffectRecorder implements SandboxProviderEffectRecorder {

    private SandboxProviderEffectState state = SandboxProviderEffectState.initial();

    @Override
    public SandboxProviderEffectState current() {
        return state;
    }

    @Override
    public SandboxProviderEffectState advance(
            long expectedVersion,
            SandboxProviderEffectPhase nextPhase,
            String providerReferenceDigest
    ) {
        if (state.version() != expectedVersion) {
            throw new IllegalStateException("effect version mismatch");
        }
        state = state.advance(nextPhase, providerReferenceDigest);
        return state;
    }
}
